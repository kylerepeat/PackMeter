package com.packmeter;

import com.packmeter.domain.PackageType;
import com.packmeter.domain.ResourcePackage;
import com.packmeter.service.BillingService;
import com.packmeter.web.BillingConflictException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Concurrent contention on a single account: row locks + conditional updates must
 * guarantee that the sum of accepted freezes never exceeds the available balance
 * and no package ever goes negative.
 */
class ConcurrencyTest extends ServiceTestBase {

    @Autowired
    private BillingService billingService;

    private long accountId;
    private long packageId;

    @BeforeEach
    void setUp() {
        cleanAll();
        accountId = newAccount();
        packageId = addPackage(accountId, PackageType.PERMANENT, 100, null);
    }

    @Test
    @DisplayName("40 threads freezing 5 each from a 100 quota: exactly 20 succeed, no negative")
    void concurrentFreezeNeverOvershoots() throws InterruptedException {
        int threads = 40;
        int each = 5;
        // Pool must be as large as the task count: every task blocks on the start
        // latch, so a smaller pool would deadlock before the race begins.
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger success = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();

        for (int i = 0; i < threads; i++) {
            final int idx = i;
            pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    billingService.freeze("cc-freeze-" + UUID.randomUUID() + "-" + idx,
                            accountId, each, null);
                    success.incrementAndGet();
                } catch (BillingConflictException e) {
                    rejected.incrementAndGet();
                } catch (Exception e) {
                    rejected.incrementAndGet();
                } finally {
                    done.countDown();
                }
            });
        }

        assertTrue(ready.await(10, TimeUnit.SECONDS));
        start.countDown();
        assertTrue(done.await(60, TimeUnit.SECONDS), "all threads finished in time");
        pool.shutdown();

        assertEquals(20, success.get(), "only 20 x 5 = 100 can be granted");
        assertEquals(20, rejected.get(), "the other 20 must be rejected");

        ResourcePackage p = pkg(packageId);
        assertEquals(0, p.getAvailableBalance(), "all available balance frozen");
        assertEquals(100, p.getFrozenBalance(), "exactly the quota is frozen, nothing more");
        assertEquals(100, p.getTotalBalance(), "total quota intact during freeze phase");
        assertTrue(p.getAvailableBalance() >= 0 && p.getFrozenBalance() >= 0,
                "negative balance is impossible");
    }

    @Test
    @DisplayName("concurrent settlements of different requests stay consistent")
    void concurrentSettle() throws InterruptedException {
        int requests = 20;
        for (int i = 0; i < requests; i++) {
            billingService.freeze("cc-settle-" + i, accountId, 5, null);
        }
        // All 100 are now frozen across 20 requests.
        assertEquals(0, pkg(packageId).getAvailableBalance());
        assertEquals(100, pkg(packageId).getFrozenBalance());

        ExecutorService pool = Executors.newFixedThreadPool(10);
        CountDownLatch done = new CountDownLatch(requests);
        for (int i = 0; i < requests; i++) {
            final int idx = i;
            pool.submit(() -> {
                try {
                    // Half under-use (refund 2), half exact.
                    long finalQty = idx % 2 == 0 ? 3 : 5;
                    billingService.settle("cc-settle-" + idx, finalQty);
                } finally {
                    done.countDown();
                }
            });
        }
        assertTrue(done.await(60, TimeUnit.SECONDS));
        pool.shutdown();

        ResourcePackage p = pkg(packageId);
        assertEquals(0, p.getFrozenBalance(), "all freezes closed");
        // 10 requests x 3 + 10 x 5 = 80 consumed, 20 refunded:
        // granted 100 - 80 consumed = 20 remaining total, all available again.
        assertEquals(20, p.getTotalBalance());
        assertEquals(20, p.getAvailableBalance());
    }
}
