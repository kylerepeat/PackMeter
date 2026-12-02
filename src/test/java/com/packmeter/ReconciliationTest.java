package com.packmeter;

import com.packmeter.domain.LedgerAction;
import com.packmeter.domain.PackageType;
import com.packmeter.domain.ResourcePackage;
import com.packmeter.service.BillingService;
import com.packmeter.service.ReconciliationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Daily reconciliation must balance: opening quota + refunds - consumption == closing
 * balance for every prepaid package, and used credit == postpaid_used for postpaid.
 */
class ReconciliationTest extends ServiceTestBase {

    @Autowired
    private BillingService billingService;

    @Autowired
    private ReconciliationService reconciliationService;

    private long accountId;
    private long trialId;
    private long promoId;
    private long permanentId;
    private long postpaidId;

    @BeforeEach
    void setUp() {
        cleanAll();
        accountId = newAccount();
        trialId = addPackage(accountId, PackageType.FREE_TRIAL, 100, null);
        promoId = addPackage(accountId, PackageType.PROMO, 200, null);
        permanentId = addPackage(accountId, PackageType.PERMANENT, 500, null);
        postpaidId = addPostpaid(accountId, 1000);
    }

    @Test
    @DisplayName("a full freeze/settle/refund cycle reconciles to the penny")
    void dailyReportBalances() {
        // Freeze 350: trial 100 + promo 200 + permanent 50.
        billingService.freeze("recon-1", accountId, 350, null);
        // Use only 300 -> 50 refunded to the permanent package.
        billingService.settle("recon-1", 300);

        // Another request that over-runs into postpaid.
        billingService.freeze("recon-2", accountId, 400, null);
        billingService.settle("recon-2", 470); // 70 overage -> permanent available + postpaid

        ReconciliationService.DailyReport report =
                reconciliationService.report(accountId, LocalDate.now());

        assertTrue(report.accountBalanced(), "all package invariants must hold");
        for (ReconciliationService.PackageDailyLine line : report.packages()) {
            assertTrue(line.balanced(), "package " + line.packageId() + " must balance: " + line);
        }

        // Day activity totals.
        assertEquals(770, report.dayConsumed(), "300 + 470 real consumption");
        assertEquals(50, report.dayRefunded(), "the 50 unused permanent freeze");
        assertEquals(750, report.dayFrozen(), "350 + 400 frozen during the day");
        assertEquals(0, report.dayReleased());

        // Explicit per-package checks.
        ReconciliationService.PackageDailyLine trial = line(trialId, report);
        assertEquals(100, trial.openingTotal());
        assertEquals(100, trial.dayConsumed());
        assertEquals(0, trial.closingTotal());

        ReconciliationService.PackageDailyLine promo = line(promoId, report);
        assertEquals(200, promo.openingTotal());
        assertEquals(200, promo.dayConsumed());

        ReconciliationService.PackageDailyLine permanent = line(permanentId, report);
        assertEquals(500, permanent.openingTotal());
        // Ledger truth for the permanent package, derived independently of the report.
        long permanentConsumed = packageLedgerQty(permanentId,
                LedgerAction.SETTLE_CONSUME, LedgerAction.EXTRA_DEDUCT);
        long permanentRefunded = packageLedgerQty(permanentId,
                LedgerAction.SETTLE_REFUND, LedgerAction.TIMEOUT_RELEASE, LedgerAction.MANUAL_RELEASE);
        assertEquals(permanentConsumed, permanent.dayConsumed());
        assertEquals(permanentRefunded, permanent.dayRefunded());
        // Granted 500 - all-time consumed == remaining total (refunds already live inside total).
        assertEquals(500 - permanentConsumed, permanent.closingTotal(),
                "opening - consumed == closing");
        assertEquals(permanent.closingTotal(),
                permanent.closingAvailable() + permanent.closingFrozen());

        ReconciliationService.PackageDailyLine postpaid = line(postpaidId, report);
        assertEquals(1000, postpaid.openingTotal());
        assertEquals(postpaid.postpaidUsed(), postpaid.dayConsumed(),
                "postpaid day consumption is booked as used credit");
        assertEquals(packageLedgerQty(postpaidId,
                LedgerAction.SETTLE_CONSUME, LedgerAction.EXTRA_DEDUCT),
                postpaid.postpaidUsed());
    }

    private long packageLedgerQty(long packageId, LedgerAction... actions) {
        return ledgerRepo.findByAccountAndDay(accountId,
                        java.time.OffsetDateTime.now().minusDays(1),
                        java.time.OffsetDateTime.now().plusDays(1)).stream()
                .filter(l -> l.getPackageId() == packageId)
                .filter(l -> java.util.Arrays.asList(actions).contains(l.getAction()))
                .mapToLong(com.packmeter.domain.BillingLedger::getQty)
                .sum();
    }

    @Test
    @DisplayName("timeout releases appear in the day report and still balance")
    void timeoutReleaseInReport() {
        billingService.freeze("recon-timeout", accountId, 80,
                java.time.OffsetDateTime.now().minusSeconds(1));
        billingService.releaseExpiredFreezes(java.time.OffsetDateTime.now());

        ReconciliationService.DailyReport report =
                reconciliationService.report(accountId, LocalDate.now());

        assertTrue(report.accountBalanced());
        assertEquals(80, report.dayReleased());
        assertEquals(80, report.dayRefunded(), "timeout release is also a refund event");
        assertEquals(0, report.currentFrozen());
        for (ResourcePackage p : packages(accountId)) {
            assertEquals(0, p.getFrozenBalance());
        }
    }

    @Test
    @DisplayName("empty day report balances with zeroed activity")
    void emptyDayBalances() {
        ReconciliationService.DailyReport report =
                reconciliationService.report(accountId, LocalDate.now());
        assertTrue(report.accountBalanced());
        assertEquals(0, report.dayConsumed());
        assertEquals(0, report.dayRefunded());
        assertEquals(1800, report.packages().stream()
                .mapToLong(ReconciliationService.PackageDailyLine::closingTotal).sum());
    }

    private ReconciliationService.PackageDailyLine line(long packageId,
                                                        ReconciliationService.DailyReport report) {
        return report.packages().stream()
                .filter(l -> l.packageId() == packageId)
                .findFirst()
                .orElseThrow(() -> new AssertionError("missing line for package " + packageId));
    }
}
