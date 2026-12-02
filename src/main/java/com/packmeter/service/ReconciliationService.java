package com.packmeter.service;

import com.packmeter.domain.BillingLedger;
import com.packmeter.domain.LedgerAction;
import com.packmeter.domain.PackageType;
import com.packmeter.domain.ResourcePackage;
import com.packmeter.repository.LedgerRepository;
import com.packmeter.repository.PackageRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * Daily reconciliation.
 *
 * Two layers of figures are produced:
 *  - day-scoped activity: consumption / refund / freeze / release within the day
 *  - all-time invariants per package: opening quota, all-time consumption and refunds,
 *    closing live balance, and a balanced flag derived purely from ledger arithmetic.
 */
@Service
public class ReconciliationService {

    private final PackageRepository packageRepo;
    private final LedgerRepository ledgerRepo;

    public ReconciliationService(PackageRepository packageRepo, LedgerRepository ledgerRepo) {
        this.packageRepo = packageRepo;
        this.ledgerRepo = ledgerRepo;
    }

    public record PackageDailyLine(
            Long packageId,
            String packageType,
            Long expireAtEpochSecond,
            long openingTotal,
            long dayConsumed,
            long dayRefunded,
            long dayFrozen,
            long dayReleased,
            long closingTotal,
            long closingAvailable,
            long closingFrozen,
            long postpaidUsed,
            boolean balanced
    ) {
    }

    public record DailyReport(
            long accountId,
            String date,
            long dayConsumed,
            long dayRefunded,
            long dayFrozen,
            long dayReleased,
            long currentFrozen,
            List<PackageDailyLine> packages,
            boolean accountBalanced
    ) {
    }

    @Transactional(readOnly = true)
    public DailyReport report(long accountId, LocalDate date) {
        // Day boundaries in the server's local zone: ledger timestamps created "today"
        // must fall inside today's window regardless of the UTC offset.
        ZoneId zone = ZoneId.systemDefault();
        OffsetDateTime from = date.atStartOfDay(zone).toOffsetDateTime();
        OffsetDateTime to = date.plusDays(1).atStartOfDay(zone).toOffsetDateTime();

        List<ResourcePackage> packages = packageRepo.findByAccount(accountId);
        List<BillingLedger> dayLedgers = ledgerRepo.findByAccountAndDay(accountId, from, to);

        List<PackageDailyLine> lines = new ArrayList<>();
        boolean accountBalanced = true;
        long dayConsumed = 0;
        long dayRefunded = 0;
        long dayFrozen = 0;
        long dayReleased = 0;
        long currentFrozen = 0;

        for (ResourcePackage p : packages) {
            long dConsume = daySum(dayLedgers, p.getId(),
                    LedgerAction.SETTLE_CONSUME, LedgerAction.EXTRA_DEDUCT);
            long dRefund = daySum(dayLedgers, p.getId(),
                    LedgerAction.SETTLE_REFUND, LedgerAction.TIMEOUT_RELEASE, LedgerAction.MANUAL_RELEASE);
            long dFreeze = daySum(dayLedgers, p.getId(), LedgerAction.FREEZE);
            long dRelease = daySum(dayLedgers, p.getId(),
                    LedgerAction.TIMEOUT_RELEASE, LedgerAction.MANUAL_RELEASE);

            long pkgConsumeAll = allTimeSum(accountId, p.getId(),
                    LedgerAction.SETTLE_CONSUME, LedgerAction.EXTRA_DEDUCT);

            long openingTotal;
            boolean balanced;
            if (p.getPackageType() == PackageType.POSTPAID) {
                // Postpaid: consumed credit equals postpaid_used and stays within the credit limit.
                openingTotal = p.getCreditLimit();
                balanced = p.getPostpaidUsed() == pkgConsumeAll
                        && p.getAvailableBalance() + p.getFrozenBalance() + p.getPostpaidUsed()
                        == p.getCreditLimit();
            } else {
                // Prepaid: granted quota == remaining total + everything ever consumed.
                // Refunds only move frozen back to total; they never restore consumed quota,
                // so the opening figure is total + consumption (refunds excluded).
                openingTotal = p.getTotalBalance() + pkgConsumeAll;
                balanced = openingTotal - pkgConsumeAll == p.getTotalBalance()
                        && p.getAvailableBalance() + p.getFrozenBalance() == p.getTotalBalance();
            }
            if (!balanced) {
                accountBalanced = false;
            }

            dayConsumed += dConsume;
            dayRefunded += dRefund;
            dayFrozen += dFreeze;
            dayReleased += dRelease;
            currentFrozen += p.getFrozenBalance();

            lines.add(new PackageDailyLine(
                    p.getId(),
                    p.getPackageType().name(),
                    p.getExpireAt() == null ? null : p.getExpireAt().toEpochSecond(),
                    openingTotal,
                    dConsume,
                    dRefund,
                    dFreeze,
                    dRelease,
                    p.getTotalBalance(),
                    p.getAvailableBalance(),
                    p.getFrozenBalance(),
                    p.getPostpaidUsed(),
                    balanced));
        }

        return new DailyReport(accountId, date.toString(),
                dayConsumed, dayRefunded, dayFrozen, dayReleased, currentFrozen,
                lines, accountBalanced);
    }

    private long daySum(List<BillingLedger> ledgers, long packageId, LedgerAction... actions) {
        long total = 0;
        for (BillingLedger l : ledgers) {
            if (l.getPackageId() == packageId && matches(l.getAction(), actions)) {
                total += l.getQty();
            }
        }
        return total;
    }

    private long allTimeSum(long accountId, long packageId, LedgerAction... actions) {
        long total = 0;
        for (LedgerAction action : actions) {
            total += ledgerRepo.sumQtyByActionAndPackage(accountId, packageId, action);
        }
        return total;
    }

    private boolean matches(LedgerAction candidate, LedgerAction... wanted) {
        for (LedgerAction a : wanted) {
            if (a == candidate) {
                return true;
            }
        }
        return false;
    }
}
