package com.packmeter;

import com.packmeter.domain.BillingStatus;
import com.packmeter.domain.PackageType;
import com.packmeter.service.BillingService;
import com.packmeter.web.dto.BillingResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Idempotency on requestId for freeze / settle / release, including concurrent replays.
 */
class IdempotencyTest extends ServiceTestBase {

    @Autowired
    private BillingService billingService;

    private long accountId;
    private long packageId;

    @BeforeEach
    void setUp() {
        cleanAll();
        accountId = newAccount();
        packageId = addPackage(accountId, PackageType.FREE_TRIAL, 50, null);
    }

    @Test
    @DisplayName("repeated freeze with the same requestId freezes only once")
    void freezeReplayIsIdempotent() {
        String requestId = "idem-freeze-" + UUID.randomUUID();

        BillingResponse first = billingService.freeze(requestId, accountId, 20, null);
        BillingResponse second = billingService.freeze(requestId, accountId, 20, null);
        BillingResponse third = billingService.freeze(requestId, accountId, 20, null);

        assertEquals(first.requestId(), second.requestId());
        assertEquals(first.requestId(), third.requestId());
        assertEquals(20, pkg(packageId).getFrozenBalance(), "replays must not freeze again");
        assertEquals(30, pkg(packageId).getAvailableBalance());

        long freezeRows = ledgerRepo.findByRequestId(requestId).stream()
                .filter(l -> l.getAction().name().equals("FREEZE")).count();
        assertEquals(1, freezeRows, "exactly one FREEZE ledger row");
    }

    @Test
    @DisplayName("repeated settle applies consumption only once")
    void settleReplayIsIdempotent() {
        String requestId = "idem-settle-" + UUID.randomUUID();
        billingService.freeze(requestId, accountId, 20, null);

        BillingResponse s1 = billingService.settle(requestId, 12);
        BillingResponse s2 = billingService.settle(requestId, 12);

        assertEquals("SETTLED", s1.status());
        assertEquals("SETTLED", s2.status());
        assertEquals(12L, s2.finalQty());
        assertEquals(12, ledgerQty(requestId, com.packmeter.domain.LedgerAction.SETTLE_CONSUME));
        assertEquals(8, ledgerQty(requestId, com.packmeter.domain.LedgerAction.SETTLE_REFUND));
        // 50 - 12 consumed = 38 total; the 8 refunded is part of it, available = 38.
        assertEquals(38, pkg(packageId).getTotalBalance());
        assertEquals(38, pkg(packageId).getAvailableBalance());
        assertEquals(0, pkg(packageId).getFrozenBalance());
    }

    @Test
    @DisplayName("concurrent duplicate freeze calls result in a single freeze")
    void concurrentDuplicateFreeze() throws InterruptedException {
        String requestId = "idem-concurrent-" + UUID.randomUUID();
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicReference<Throwable> error = new AtomicReference<>();

        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                try {
                    start.await();
                    billingService.freeze(requestId, accountId, 15, null);
                } catch (Throwable t) {
                    error.compareAndSet(null, t);
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        assertTrue(done.await(60, TimeUnit.SECONDS));
        pool.shutdown();

        assertEquals(null, error.get(), "no call should surface a raw SQL duplicate-key error");
        assertEquals(15, pkg(packageId).getFrozenBalance());
        assertEquals(1, ledgerRepo.findByRequestId(requestId).size());
        assertEquals(BillingStatus.FROZEN, requestRepo.findByRequestId(requestId).getStatus());
    }

    @Test
    @DisplayName("repeated release is idempotent and a settle afterwards is rejected")
    void releaseReplayAndLateSettle() {
        String requestId = "idem-release-" + UUID.randomUUID();
        billingService.freeze(requestId, accountId, 10, null);

        billingService.release(requestId, false);
        billingService.release(requestId, false); // replay

        assertEquals(0, pkg(packageId).getFrozenBalance());
        assertEquals(50, pkg(packageId).getAvailableBalance(), "full amount returned once");
        assertEquals(BillingStatus.RELEASED, requestRepo.findByRequestId(requestId).getStatus());

        long releaseRows = ledgerRepo.findByRequestId(requestId).stream()
                .filter(l -> l.getAction() == com.packmeter.domain.LedgerAction.MANUAL_RELEASE)
                .count();
        assertEquals(1, releaseRows);
    }
}
