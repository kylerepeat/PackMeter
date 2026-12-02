package com.packmeter.web;

import com.packmeter.service.BillingService;
import com.packmeter.web.dto.BillingResponse;
import com.packmeter.web.dto.FreezeRequest;
import com.packmeter.web.dto.ReleaseRequest;
import com.packmeter.web.dto.SettleRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

@RestController
@RequestMapping("/api/billing")
public class BillingController {

    private final BillingService billingService;

    public BillingController(BillingService billingService) {
        this.billingService = billingService;
    }

    /** Phase 1: pre-authorize and freeze an estimated quantity across packages. */
    @PostMapping("/freeze")
    public BillingResponse freeze(@Valid @RequestBody FreezeRequest req) {
        OffsetDateTime custom = req.expireAtEpochSecond() == null ? null
                : OffsetDateTime.ofInstant(
                        java.time.Instant.ofEpochSecond(req.expireAtEpochSecond()), ZoneOffset.UTC);
        return billingService.freeze(req.requestId(), req.accountId(),
                req.estimatedQty(), custom);
    }

    /** Phase 2: settle against the real consumption; refunds or extra deductions follow. */
    @PostMapping("/settle")
    public BillingResponse settle(@Valid @RequestBody SettleRequest req) {
        return billingService.settle(req.requestId(), req.finalQty());
    }

    /** Explicit release of a still-frozen request. */
    @PostMapping("/release")
    public BillingResponse release(@Valid @RequestBody ReleaseRequest req) {
        return billingService.release(req.requestId(), false);
    }

    @GetMapping("/requests/{requestId}")
    public BillingResponse inspect(@PathVariable String requestId) {
        return billingService.inspect(requestId);
    }
}
