package com.packmeter;

import com.packmeter.domain.BillingStatus;
import com.packmeter.domain.LedgerAction;
import com.packmeter.domain.PackageType;
import com.packmeter.service.BillingService;
import com.packmeter.service.FreezeSweeper;
import com.packmeter.web.BillingConflictException;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.OffsetDateTime;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Timeout auto-release of stale freezes and rejection of late settlements.
 */
class TimeoutReleaseTest extends ServiceTestBase {

    @Autowired
    private BillingService billingService;

    @Autowired
    private FreezeSweeper sweeper;

    private long accountId;
    private long trialId;
    private long permanentId;

    @BeforeEach
    void setUp() {
        cleanAll();
        accountId = newAccount();
        trialId = addPackage(accountId, PackageType.FREE_TRIAL, 30, null);
        permanentId = addPackage(accountId, PackageType.PERMANENT, 70, null);
    }

    @Test
    @DisplayName("sweeper releases an expired freeze and returns quota to the packages")
    void sweeperReleasesExpiredFreeze() {
        // Freeze 50 with an expiry already in the past.
        OffsetDateTime past = OffsetDateTime.now().minusSeconds(1);
        billingService.freeze("timeout-1", accountId, 50, past);

        assertEquals(BillingStatus.FROZEN, requestRepo.findByRequestId("timeout-1").getStatus());

        // The scheduled sweeper may win the race; releaseExpiredFreezes is idempotent,
        // so assert on the resulting state rather than the exact row count of one call.
        billingService.releaseExpiredFreezes(OffsetDateTime.now());
        Awaitility.await().atMost(3, TimeUnit.SECONDS).untilAsserted(() ->
                assertEquals(BillingStatus.RELEASED,
                        requestRepo.findByRequestId("timeout-1").getStatus()));

        assertEquals(BillingStatus.RELEASED, requestRepo.findByRequestId("timeout-1").getStatus());
        assertEquals(30, pkg(trialId).getAvailableBalance(), "trial quota fully returned");
        assertEquals(70, pkg(permanentId).getAvailableBalance(), "permanent quota fully returned");
        assertEquals(0, pkg(trialId).getFrozenBalance());
        assertEquals(0, pkg(permanentId).getFrozenBalance());
        assertEquals(50, ledgerQty("timeout-1", LedgerAction.TIMEOUT_RELEASE));
    }

    @Test
    @DisplayName("late settlement after timeout release is rejected")
    void lateSettlementRejected() {
        billingService.freeze("timeout-2", accountId, 40, OffsetDateTime.now().minusSeconds(1));
        billingService.releaseExpiredFreezes(OffsetDateTime.now());

        BillingConflictException ex = assertThrows(BillingConflictException.class,
                () -> billingService.settle("timeout-2", 40));
        assertTrue(ex.getMessage().contains("released after timeout"),
                "error message should explain the rejection: " + ex.getMessage());

        // Quota was returned and the rejection changes nothing.
        assertEquals(BillingStatus.RELEASED, requestRepo.findByRequestId("timeout-2").getStatus());
        assertEquals(30, pkg(trialId).getAvailableBalance());
        assertEquals(70, pkg(permanentId).getAvailableBalance());
    }

    @Test
    @DisplayName("the scheduled sweeper picks up expired freezes without a manual call")
    void scheduledSweepWorks() {
        // The sweeper runs every 500ms in tests; give this freeze a 300ms lifetime.
        String requestId = "timeout-scheduled";
        billingService.freeze(requestId, accountId, 25,
                OffsetDateTime.now().plusNanos(300_000_000L));

        Awaitility.await()
                .atMost(10, TimeUnit.SECONDS)
                .pollInterval(200, TimeUnit.MILLISECONDS)
                .untilAsserted(() ->
                        assertEquals(BillingStatus.RELEASED,
                                requestRepo.findByRequestId(requestId).getStatus()));

        assertEquals(25, ledgerQty(requestId, LedgerAction.TIMEOUT_RELEASE));
        assertEquals(0, pkg(trialId).getFrozenBalance() + pkg(permanentId).getFrozenBalance());
    }

    @Test
    @DisplayName("non-expired freezes are left untouched by the sweeper")
    void freshFreezeNotReleased() {
        billingService.freeze("timeout-fresh", accountId, 10,
                OffsetDateTime.now().plusHours(1));
        int released = billingService.releaseExpiredFreezes(OffsetDateTime.now());
        assertEquals(0, released);
        assertEquals(BillingStatus.FROZEN,
                requestRepo.findByRequestId("timeout-fresh").getStatus());
    }
}
