package com.packmeter.service;

import com.packmeter.domain.BillingLedger;
import com.packmeter.domain.BillingRequest;
import com.packmeter.domain.BillingStatus;
import com.packmeter.domain.LedgerAction;
import com.packmeter.domain.PackageType;
import com.packmeter.domain.ResourcePackage;
import com.packmeter.repository.BillingRequestRepository;
import com.packmeter.repository.LedgerRepository;
import com.packmeter.repository.PackageRepository;
import com.packmeter.web.BillingConflictException;
import com.packmeter.web.NotFoundException;
import com.packmeter.web.dto.BillingResponse;
import com.packmeter.web.dto.SplitView;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Two-phase billing core.
 *
 * Concurrency model: every write runs in a transaction with PostgreSQL's default
 * READ COMMITTED isolation. The request row drives the state machine / idempotency,
 * then package rows are locked in one deterministic priority order (free-trial, promo
 * by earliest expiry, permanent, postpaid) via SELECT ... FOR UPDATE, which both
 * serializes concurrent writers on the same account and prevents deadlocks (every
 * transaction takes locks in the same order). All balance changes are conditional
 * UPDATE ... WHERE available_balance >= qty, backed by CHECK constraints, so a
 * negative balance is impossible even under heavy contention.
 */
@Service
public class BillingService {

    private final PackageRepository packageRepo;
    private final BillingRequestRepository requestRepo;
    private final LedgerRepository ledgerRepo;
    private final long freezeTtlSeconds;

    public BillingService(PackageRepository packageRepo,
                          BillingRequestRepository requestRepo,
                          LedgerRepository ledgerRepo,
                          @Value("${billing.freeze-ttl-seconds:300}") long freezeTtlSeconds) {
        this.packageRepo = packageRepo;
        this.requestRepo = requestRepo;
        this.ledgerRepo = ledgerRepo;
        this.freezeTtlSeconds = freezeTtlSeconds;
    }

    public long getFreezeTtlSeconds() {
        return freezeTtlSeconds;
    }

    // ------------------------------------------------------------------ phase 1: freeze

    @Transactional(rollbackFor = Exception.class)
    public BillingResponse freeze(String requestId, long accountId, long estimatedQty,
                                  OffsetDateTime customExpire) {
        OffsetDateTime now = OffsetDateTime.now();

        // Idempotency: same request id returns the original result instead of double freezing.
        BillingRequest existing = requestRepo.findByRequestId(requestId);
        if (existing != null) {
            return buildResponse(existing);
        }

        List<ResourcePackage> packages = packageRepo.lockUsablePackages(accountId, now);
        long capacity = packages.stream().mapToLong(ResourcePackage::getAvailableBalance).sum();
        if (capacity < estimatedQty) {
            throw new BillingConflictException(
                    "insufficient balance: need " + estimatedQty + ", usable " + capacity);
        }

        OffsetDateTime expireAt = customExpire != null
                ? customExpire
                : now.plusSeconds(freezeTtlSeconds);

        BillingRequest request = new BillingRequest();
        request.setRequestId(requestId);
        request.setAccountId(accountId);
        request.setEstimatedQty(estimatedQty);
        request.setExpireAt(expireAt);
        // ON CONFLICT DO NOTHING: a concurrent freeze with the same requestId either
        // commits first (we then treat this call as an idempotent replay) or is still
        // in flight (PG blocks us until it resolves).
        if (!requestRepo.insertIfAbsent(request)) {
            return buildResponse(requestRepo.findByRequestId(requestId));
        }

        List<BillingLedger> newLedgers = new ArrayList<>();
        long remaining = estimatedQty;
        for (ResourcePackage p : packages) {
            if (remaining <= 0) {
                break;
            }
            long take = Math.min(remaining, p.getAvailableBalance());
            if (take <= 0) {
                continue;
            }
            int updated = packageRepo.freeze(p, take);
            if (updated == 0) {
                // Defensive: row lock + conditional update should always succeed here.
                throw new BillingConflictException("freeze conflict on package " + p.getId());
            }
            ResourcePackage after = packageRepo.findById(p.getId());
            newLedgers.add(ledger(requestId, accountId, after, LedgerAction.FREEZE, take));
            remaining -= take;
        }
        if (remaining != 0) {
            throw new BillingConflictException("freeze short by " + remaining);
        }
        persistLedgers(newLedgers);

        return buildResponse(requestRepo.findByRequestId(requestId));
    }

    // ---------------------------------------------------------------- phase 2: settle

    @Transactional(rollbackFor = Exception.class)
    public BillingResponse settle(String requestId, long finalQty) {
        BillingRequest request = requestRepo.lockByRequestId(requestId);
        if (request == null) {
            throw new NotFoundException("unknown requestId: " + requestId);
        }
        if (request.getStatus() == BillingStatus.RELEASED) {
            // The freeze was auto-swept after timeout; a late settlement must be rejected.
            throw new BillingConflictException(
                    "request " + requestId + " was already released after timeout; settlement rejected");
        }
        if (request.getStatus() == BillingStatus.SETTLED) {
            // Idempotent replay.
            return buildResponse(request);
        }

        long accountId = request.getAccountId();
        OffsetDateTime now = OffsetDateTime.now();
        List<BillingLedger> freezeSplits = freezeLedgers(requestId);
        long frozenTotal = freezeSplits.stream().mapToLong(BillingLedger::getQty).sum();

        List<BillingLedger> newLedgers = new ArrayList<>();

        if (finalQty <= frozenTotal) {
            // Under or equal use: consume finalQty along the split order, refund the rest
            // back to the exact package it was frozen on (multi-refund).
            long stillToConsume = finalQty;
            for (BillingLedger split : freezeSplits) {
                ResourcePackage p = packageRepo.findById(split.getPackageId());
                if (stillToConsume > 0) {
                    long consume = Math.min(stillToConsume, split.getQty());
                    applyConsumeFrozen(accountId, requestId, p, consume, newLedgers);
                    stillToConsume -= consume;
                    long refund = split.getQty() - consume;
                    if (refund > 0) {
                        applyUnfreeze(accountId, requestId, p, refund,
                                LedgerAction.SETTLE_REFUND, newLedgers);
                    }
                } else {
                    // Entire split unused -> refund as-is to its original package.
                    applyUnfreeze(accountId, requestId, p, split.getQty(),
                            LedgerAction.SETTLE_REFUND, newLedgers);
                }
            }
        } else {
            // Over use: first convert every frozen split into real consumption...
            for (BillingLedger split : freezeSplits) {
                ResourcePackage p = packageRepo.findById(split.getPackageId());
                applyConsumeFrozen(accountId, requestId, p, split.getQty(), newLedgers);
            }
            // ...then deduct the overage live, again by package priority.
            long overage = finalQty - frozenTotal;
            deductOverage(requestId, accountId, overage, now, newLedgers);
        }

        persistLedgers(newLedgers);
        requestRepo.markSettled(requestId, finalQty);
        return buildResponse(requestRepo.findByRequestId(requestId));
    }

    // ----------------------------------------------------------------- release

    @Transactional(rollbackFor = Exception.class)
    public BillingResponse release(String requestId, boolean timeout) {
        BillingRequest request = requestRepo.lockByRequestId(requestId);
        if (request == null) {
            throw new NotFoundException("unknown requestId: " + requestId);
        }
        if (request.getStatus() == BillingStatus.RELEASED) {
            return buildResponse(request); // idempotent replay
        }
        if (request.getStatus() == BillingStatus.SETTLED) {
            throw new BillingConflictException("request " + requestId + " already settled");
        }

        LedgerAction action = timeout ? LedgerAction.TIMEOUT_RELEASE : LedgerAction.MANUAL_RELEASE;
        List<BillingLedger> newLedgers = new ArrayList<>();
        for (BillingLedger split : freezeLedgers(requestId)) {
            ResourcePackage p = packageRepo.findById(split.getPackageId());
            if (p == null) {
                throw new IllegalStateException("package " + split.getPackageId() + " vanished");
            }
            applyUnfreeze(request.getAccountId(), requestId, p, split.getQty(), action, newLedgers);
        }
        persistLedgers(newLedgers);
        requestRepo.markReleased(requestId);
        return buildResponse(requestRepo.findByRequestId(requestId));
    }

    // ------------------------------------------------------------- sweeper entry point

    /**
     * Called by the scheduled sweeper. Each expired request is released in its own
     * transaction; one bad row never blocks the rest.
     * @return number of requests released
     */
    public int releaseExpiredFreezes(OffsetDateTime now) {
        List<BillingRequest> expired = requestRepo.lockExpiredFrozen(now, 100);
        int count = 0;
        for (BillingRequest r : expired) {
            release(r.getRequestId(), true);
            count++;
        }
        return count;
    }

    // -------------------------------------------------------------------- internals

    private void deductOverage(String requestId, long accountId, long overage,
                               OffsetDateTime now, List<BillingLedger> newLedgers) {
        long remaining = overage;
        // Re-lock currently usable packages in the same deterministic priority order.
        List<ResourcePackage> packages = packageRepo.lockUsablePackages(accountId, now);
        long capacity = packages.stream().mapToLong(ResourcePackage::getAvailableBalance).sum();
        if (capacity < remaining) {
            throw new BillingConflictException(
                    "insufficient balance for overage: need " + remaining + ", usable " + capacity);
        }
        for (ResourcePackage p : packages) {
            if (remaining <= 0) {
                break;
            }
            long take = Math.min(remaining, p.getAvailableBalance());
            if (take <= 0) {
                continue;
            }
            int updated = packageRepo.deductLive(p, take);
            if (updated == 0) {
                throw new BillingConflictException("overage deduction conflict on package " + p.getId());
            }
            ResourcePackage after = packageRepo.findById(p.getId());
            newLedgers.add(ledger(requestId, accountId, after, LedgerAction.EXTRA_DEDUCT, take));
            remaining -= take;
        }
        if (remaining != 0) {
            throw new BillingConflictException("overage short by " + remaining);
        }
    }

    private void applyConsumeFrozen(long accountId, String requestId, ResourcePackage p,
                                    long qty, List<BillingLedger> newLedgers) {
        if (qty <= 0) {
            return;
        }
        int updated = packageRepo.consumeFrozen(p, qty);
        if (updated == 0) {
            throw new BillingConflictException(
                    "consume conflict on package " + p.getId() + " (frozen=" + p.getFrozenBalance() + ")");
        }
        ResourcePackage after = packageRepo.findById(p.getId());
        newLedgers.add(ledger(requestId, accountId, after, LedgerAction.SETTLE_CONSUME, qty));
    }

    private void applyUnfreeze(long accountId, String requestId, ResourcePackage p,
                               long qty, LedgerAction action, List<BillingLedger> newLedgers) {
        if (qty <= 0) {
            return;
        }
        int updated = packageRepo.unfreeze(p, qty);
        if (updated == 0) {
            throw new BillingConflictException("unfreeze conflict on package " + p.getId());
        }
        ResourcePackage after = packageRepo.findById(p.getId());
        newLedgers.add(ledger(requestId, accountId, after, action, qty));
    }

    private List<BillingLedger> freezeLedgers(String requestId) {
        return ledgerRepo.findByRequestId(requestId).stream()
                .filter(l -> l.getAction() == LedgerAction.FREEZE)
                .toList();
    }

    private BillingLedger ledger(String requestId, long accountId, ResourcePackage after,
                                 LedgerAction action, long qty) {
        BillingLedger l = new BillingLedger();
        l.setRequestId(requestId);
        l.setAccountId(accountId);
        l.setPackageId(after.getId());
        l.setAction(action);
        l.setQty(qty);
        l.setAvailableAfter(after.getAvailableBalance());
        l.setFrozenAfter(after.getFrozenBalance());
        return l;
    }

    private void persistLedgers(List<BillingLedger> ledgers) {
        for (BillingLedger l : ledgers) {
            ledgerRepo.insert(l);
        }
    }

    private BillingResponse buildResponse(BillingRequest request) {
        List<BillingLedger> ledgers = ledgerRepo.findByRequestId(request.getRequestId());
        Map<Long, ResourcePackage> index = new HashMap<>();
        for (ResourcePackage p : packageRepo.findByAccount(request.getAccountId())) {
            index.put(p.getId(), p);
        }
        List<SplitView> splits = SplitView.ofLedgers(ledgers, index);
        long affected;
        if (request.getStatus() == BillingStatus.FROZEN) {
            // During the freeze phase "affected" means the quantity currently held.
            affected = ledgers.stream()
                    .filter(l -> l.getAction() == LedgerAction.FREEZE)
                    .mapToLong(BillingLedger::getQty)
                    .sum();
        } else if (request.getStatus() == BillingStatus.SETTLED) {
            // After settlement "affected" means real consumption (frozen + overage),
            // never refunds, and FREEZE rows are not counted again.
            affected = ledgers.stream()
                    .filter(l -> l.getAction() == LedgerAction.SETTLE_CONSUME
                            || l.getAction() == LedgerAction.EXTRA_DEDUCT)
                    .mapToLong(BillingLedger::getQty)
                    .sum();
        } else {
            // RELEASED: the whole freeze was returned, nothing was consumed.
            affected = 0;
        }
        return new BillingResponse(
                request.getRequestId(),
                request.getAccountId(),
                request.getStatus().name(),
                request.getEstimatedQty(),
                request.getFinalQty(),
                affected,
                splits);
    }

    /** Snapshot used by the dashboard / query API. */
    @Transactional(readOnly = true)
    public BillingResponse inspect(String requestId) {
        BillingRequest request = requestRepo.findByRequestId(requestId);
        if (request == null) {
            throw new NotFoundException("unknown requestId: " + requestId);
        }
        return buildResponse(request);
    }
}
