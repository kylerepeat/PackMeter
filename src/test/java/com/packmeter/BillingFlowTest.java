package com.packmeter;

import com.packmeter.domain.LedgerAction;
import com.packmeter.domain.PackageType;
import com.packmeter.domain.ResourcePackage;
import com.packmeter.service.BillingService;
import com.packmeter.web.BillingConflictException;
import com.packmeter.web.dto.BillingResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cross-package freeze splits and two-phase settle (multi-refund / extra deduction),
 * plus deduction priority including near-expiry promo ordering.
 */
class BillingFlowTest extends ServiceTestBase {

    @Autowired
    private BillingService billingService;

    private long accountId;
    private long trialId;      // FREE_TRIAL 100
    private long promoSoonId;  // PROMO 60, expires in 1 day
    private long promoLaterId; // PROMO 200, expires in 30 days
    private long permanentId;  // PERMANENT 500
    private long postpaidId;   // POSTPAID limit 1000

    @BeforeEach
    void setUp() {
        cleanAll();
        accountId = newAccount();
        OffsetDateTime now = OffsetDateTime.now();
        trialId = addPackage(accountId, PackageType.FREE_TRIAL, 100, now.plusDays(7));
        promoSoonId = addPackage(accountId, PackageType.PROMO, 60, now.plusDays(1));
        promoLaterId = addPackage(accountId, PackageType.PROMO, 200, now.plusDays(30));
        permanentId = addPackage(accountId, PackageType.PERMANENT, 500, null);
        postpaidId = addPostpaid(accountId, 1000);
    }

    @Test
    @DisplayName("freeze splits across packages in priority order")
    void freezeSplitsAcrossPackages() {
        // 100 trial + 60 soon promo + 200 later promo = 360 needed, spanning all three.
        BillingResponse resp = billingService.freeze("req-split-1", accountId, 360, null);

        Map<Long, Long> frozenByPkg = resp.splits().stream()
                .filter(s -> "FREEZE".equals(s.action()))
                .collect(Collectors.toMap(
                        com.packmeter.web.dto.SplitView::packageId,
                        com.packmeter.web.dto.SplitView::qty));

        assertEquals(100L, frozenByPkg.get(trialId), "free trial fully frozen first");
        assertEquals(60L, frozenByPkg.get(promoSoonId), "near-expiry promo frozen second");
        assertEquals(200L, frozenByPkg.get(promoLaterId), "later promo frozen third");
        assertEquals(3, frozenByPkg.size());

        assertEquals(0L, pkg(trialId).getAvailableBalance());
        assertEquals(100L, pkg(trialId).getFrozenBalance());
        assertEquals(0L, pkg(promoSoonId).getAvailableBalance());
        assertEquals(200L, pkg(promoLaterId).getFrozenBalance());
        // Permanent and postpaid untouched.
        assertEquals(500L, pkg(permanentId).getAvailableBalance());
        assertEquals(1000L, pkg(postpaidId).getAvailableBalance());

        // A ledger row exists for every split.
        assertEquals(3, ledgerRepo.findByRequestId("req-split-1").size());
    }

    @Test
    @DisplayName("near-expiry promo is deducted before later-expiring promo")
    void promoNearExpiryFirst() {
        BillingResponse resp = billingService.freeze("req-promo-prio", accountId, 120, null);
        Map<Long, Long> frozenByPkg = resp.splits().stream()
                .filter(s -> "FREEZE".equals(s.action()))
                .collect(Collectors.toMap(
                        com.packmeter.web.dto.SplitView::packageId,
                        com.packmeter.web.dto.SplitView::qty));

        // Trial 100 first, then the expiring-soon promo (60) rather than the later one.
        assertEquals(100L, frozenByPkg.get(trialId));
        assertEquals(20L, frozenByPkg.get(promoSoonId));
        assertTrue(!frozenByPkg.containsKey(promoLaterId), "later promo must not be touched");
    }

    @Test
    @DisplayName("settle under-use refunds the unused part to the original packages")
    void settleUnderUseRefunds() {
        billingService.freeze("req-under", accountId, 360, null);
        // Only 280 calls were really used: trial 100 + soon promo 60 + 120 of later promo.
        BillingResponse settled = billingService.settle("req-under", 280);

        // Consumed: 100 + 60 + 120 = 280
        assertEquals(280, ledgerQty("req-under", LedgerAction.SETTLE_CONSUME));
        // Refund: 80 back to the later promo package specifically.
        assertEquals(80, ledgerQty("req-under", LedgerAction.SETTLE_REFUND));

        ResourcePackage later = pkg(promoLaterId);
        // 200 granted: 120 consumed (total reduced) and 80 refunded (available restored).
        assertEquals(80, later.getTotalBalance(), "200 granted - 120 consumed");
        assertEquals(80, later.getAvailableBalance(), "80 refunded to the same package");
        assertEquals(0, later.getFrozenBalance(), "no frozen residue");

        ResourcePackage trial = pkg(trialId);
        assertEquals(0, trial.getTotalBalance());
        assertEquals(0, trial.getFrozenBalance());

        // The refund ledger line points at the exact package the freeze came from.
        long refundedToLater = ledgerRepo.findByRequestId("req-under").stream()
                .filter(l -> l.getAction() == LedgerAction.SETTLE_REFUND
                        && l.getPackageId() == promoLaterId)
                .mapToLong(com.packmeter.domain.BillingLedger::getQty)
                .sum();
        assertEquals(80, refundedToLater);
        assertEquals("SETTLED", settled.status());
    }

    @Test
    @DisplayName("settle equal to freeze consumes everything with no refund")
    void settleExact() {
        billingService.freeze("req-exact", accountId, 150, null);
        BillingResponse settled = billingService.settle("req-exact", 150);

        assertEquals(150, ledgerQty("req-exact", LedgerAction.SETTLE_CONSUME));
        assertEquals(0, ledgerQty("req-exact", LedgerAction.SETTLE_REFUND));
        assertEquals(0, ledgerQty("req-exact", LedgerAction.EXTRA_DEDUCT));
        packages(accountId).forEach(p -> assertEquals(0, p.getFrozenBalance(),
                "package " + p.getId() + " should have no frozen residue"));
        assertNotNull(settled.finalQty());
    }

    @Test
    @DisplayName("settle over-use consumes the freeze then deducts the overage by priority")
    void settleOverUseExtraDeduct() {
        // Freeze 150 (trial 100 + soon promo 50), then really use 400.
        billingService.freeze("req-over", accountId, 150, null);
        BillingResponse settled = billingService.settle("req-over", 400);

        // Frozen 150 all consumed.
        assertEquals(150, ledgerQty("req-over", LedgerAction.SETTLE_CONSUME));
        // Overage 250: remaining soon promo 10 + later promo 200 + permanent 40.
        assertEquals(250, ledgerQty("req-over", LedgerAction.EXTRA_DEDUCT));

        ResourcePackage soon = pkg(promoSoonId);
        assertEquals(0, soon.getTotalBalance(), "60 total all consumed (50 frozen + 10 extra)");
        ResourcePackage later = pkg(promoLaterId);
        assertEquals(0, later.getTotalBalance(), "200 consumed via extra deduct");
        ResourcePackage permanent = pkg(permanentId);
        assertEquals(460, permanent.getTotalBalance(), "500 - 40 overage");
        // Postpaid still untouched because prepaid packages covered the overage.
        assertEquals(1000, pkg(postpaidId).getAvailableBalance());
        assertEquals(400L, settled.affectedQty());
    }

    @Test
    @DisplayName("overage spills into postpaid and respects the credit limit")
    void overageReachesPostpaid() {
        // Consume everything prepaid: 100 + 60 + 200 + 500 = 860, then 900 used.
        billingService.freeze("req-pp", accountId, 860, null);
        billingService.settle("req-pp", 900);

        ResourcePackage postpaid = pkg(postpaidId);
        assertEquals(40, postpaid.getPostpaidUsed(), "40 charged to postpaid credit");
        assertEquals(960, postpaid.getAvailableBalance(), "credit headroom reduced by 40");
        assertEquals(40, ledgerQty("req-pp", LedgerAction.EXTRA_DEDUCT));
    }

    @Test
    @DisplayName("freeze beyond total capacity is rejected and changes nothing")
    void insufficientBalanceRejected() {
        // Total capacity = 1860.
        assertThrows(BillingConflictException.class,
                () -> billingService.freeze("req-too-big", accountId, 2000, null));

        // Nothing was frozen.
        for (ResourcePackage p : packages(accountId)) {
            assertEquals(0, p.getFrozenBalance());
        }
        assertNullRequest("req-too-big");
    }

    @Test
    @DisplayName("overage beyond the credit limit is rejected without partial mutation")
    void overageBeyondCreditRejected() {
        billingService.freeze("req-blow", accountId, 100, null);
        // 100 frozen, requesting 5000 -> 4900 overage, total capacity only 1860.
        assertThrows(BillingConflictException.class,
                () -> billingService.settle("req-blow", 5000));
        // Transaction rolled back: freeze is still FROZEN, balances unchanged.
        assertEquals("FROZEN", requestRepo.findByRequestId("req-blow").getStatus().name());
        assertEquals(100, pkg(trialId).getFrozenBalance());
        assertEquals(0, pkg(postpaidId).getPostpaidUsed());
    }

    private void assertNullRequest(String requestId) {
        org.junit.jupiter.api.Assertions.assertNull(requestRepo.findByRequestId(requestId));
    }
}
