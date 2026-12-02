package com.packmeter.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;

/**
 * Background sweeper: releases FROZEN requests whose expire_at has passed.
 * Each release runs in its own transaction (via BillingService proxy), and late
 * settlements afterwards are rejected by the settle() state machine.
 */
@Component
@ConditionalOnProperty(name = "billing.auto-release.enabled", havingValue = "true", matchIfMissing = true)
public class FreezeSweeper {

    private static final Logger log = LoggerFactory.getLogger(FreezeSweeper.class);

    private final BillingService billingService;

    public FreezeSweeper(BillingService billingService) {
        this.billingService = billingService;
    }

    @Scheduled(fixedDelayString = "${billing.auto-release.fixed-delay-ms:5000}")
    public void sweep() {
        try {
            int released = billingService.releaseExpiredFreezes(OffsetDateTime.now());
            if (released > 0) {
                log.info("auto-released {} expired freezes", released);
            }
        } catch (Exception e) {
            // Never let one bad cycle kill the scheduler thread.
            log.warn("freeze sweep cycle failed: {}", e.getMessage());
        }
    }
}
