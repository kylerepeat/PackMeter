package com.packmeter.service;

import com.packmeter.domain.BillingLedger;
import com.packmeter.domain.BillingRequest;
import com.packmeter.domain.ResourcePackage;
import com.packmeter.repository.AccountRepository;
import com.packmeter.repository.BillingRequestRepository;
import com.packmeter.repository.LedgerRepository;
import com.packmeter.repository.PackageRepository;
import com.packmeter.web.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;

/** Read-side helpers used by the dashboard. */
@Service
public class QueryService {

    private final AccountRepository accountRepo;
    private final PackageRepository packageRepo;
    private final BillingRequestRepository requestRepo;
    private final LedgerRepository ledgerRepo;

    public QueryService(AccountRepository accountRepo,
                        PackageRepository packageRepo,
                        BillingRequestRepository requestRepo,
                        LedgerRepository ledgerRepo) {
        this.accountRepo = accountRepo;
        this.packageRepo = packageRepo;
        this.requestRepo = requestRepo;
        this.ledgerRepo = ledgerRepo;
    }

    public record PackageView(
            Long id, String packageType, long totalBalance, long availableBalance,
            long frozenBalance, long postpaidUsed, long creditLimit,
            Long expireAtEpochSecond, String status, boolean expired
    ) {
    }

    public record AccountView(Long accountId, List<PackageView> packages,
                              long totalAvailable, long totalFrozen) {
    }

    public record LedgerView(
            Long id, String requestId, Long packageId, String action, long qty,
            long availableAfter, long frozenAfter, String createdAt
    ) {
    }

    public record RequestView(
            String requestId, Long accountId, String status, long estimatedQty,
            Long finalQty, String expireAt, String settleAt, String releaseAt,
            List<LedgerView> ledgers
    ) {
    }

    @Transactional(readOnly = true)
    public AccountView account(long accountId) {
        if (!accountRepo.exists(accountId)) {
            throw new NotFoundException("unknown accountId: " + accountId);
        }
        OffsetDateTime now = OffsetDateTime.now();
        List<ResourcePackage> pkgs = packageRepo.findByAccount(accountId);
        List<PackageView> views = pkgs.stream().map(p -> new PackageView(
                p.getId(),
                p.getPackageType().name(),
                p.getTotalBalance(),
                p.getAvailableBalance(),
                p.getFrozenBalance(),
                p.getPostpaidUsed(),
                p.getCreditLimit(),
                p.getExpireAt() == null ? null : p.getExpireAt().toEpochSecond(),
                p.getStatus().name(),
                p.getExpireAt() != null && !p.getExpireAt().isAfter(now)
        )).toList();
        long available = pkgs.stream().mapToLong(ResourcePackage::getAvailableBalance).sum();
        long frozen = pkgs.stream().mapToLong(ResourcePackage::getFrozenBalance).sum();
        return new AccountView(accountId, views, available, frozen);
    }

    @Transactional(readOnly = true)
    public List<RequestView> recentRequests(long accountId) {
        return requestRepo.findByAccount(accountId).stream().map(this::toRequestView).toList();
    }

    @Transactional(readOnly = true)
    public RequestView request(String requestId) {
        BillingRequest r = requestRepo.findByRequestId(requestId);
        if (r == null) {
            throw new NotFoundException("unknown requestId: " + requestId);
        }
        return toRequestView(r);
    }

    private RequestView toRequestView(BillingRequest r) {
        List<LedgerView> ledgers = ledgerRepo.findByRequestId(r.getRequestId()).stream()
                .map(l -> new LedgerView(
                        l.getId(), l.getRequestId(), l.getPackageId(), l.getAction().name(),
                        l.getQty(), l.getAvailableAfter(), l.getFrozenAfter(),
                        l.getCreatedAt().toString()))
                .toList();
        return new RequestView(
                r.getRequestId(), r.getAccountId(), r.getStatus().name(),
                r.getEstimatedQty(), r.getFinalQty(),
                r.getExpireAt() == null ? null : r.getExpireAt().toString(),
                r.getSettleAt() == null ? null : r.getSettleAt().toString(),
                r.getReleaseAt() == null ? null : r.getReleaseAt().toString(),
                ledgers);
    }
}
