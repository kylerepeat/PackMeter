package com.packmeter;

import com.packmeter.domain.LedgerAction;
import com.packmeter.domain.PackageType;
import com.packmeter.domain.ResourcePackage;
import com.packmeter.repository.BillingRequestRepository;
import com.packmeter.repository.LedgerRepository;
import com.packmeter.repository.PackageRepository;
import com.packmeter.service.AccountService;
import com.packmeter.web.dto.CreatePackageRequest;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.OffsetDateTime;
import java.util.List;

/** Shared helpers: clean slate and package builders. */
public abstract class ServiceTestBase extends AbstractPgTest {

    @Autowired
    protected AccountService accountService;
    @Autowired
    protected PackageRepository packageRepo;
    @Autowired
    protected BillingRequestRepository requestRepo;
    @Autowired
    protected LedgerRepository ledgerRepo;

    protected void cleanAll() {
        ledgerRepo.getJdbc().execute(
                "TRUNCATE billing_ledger, billing_request, resource_package, account RESTART IDENTITY CASCADE");
    }

    protected long newAccount() {
        return accountService.createAccount("test-account");
    }

    protected long addPackage(long accountId, PackageType type, long balance, OffsetDateTime expireAt) {
        Long expire = expireAt == null ? null : expireAt.toEpochSecond();
        return accountService.createPackage(new CreatePackageRequest(
                accountId, type.name(), balance, balance, expire));
    }

    protected long addPostpaid(long accountId, long creditLimit) {
        return accountService.createPackage(new CreatePackageRequest(
                accountId, PackageType.POSTPAID.name(), creditLimit, creditLimit, null));
    }

    protected ResourcePackage pkg(long id) {
        return packageRepo.findById(id);
    }

    protected List<ResourcePackage> packages(long accountId) {
        return packageRepo.findByAccount(accountId);
    }

    protected long ledgerQty(String requestId, LedgerAction action) {
        return ledgerRepo.findByRequestId(requestId).stream()
                .filter(l -> l.getAction() == action)
                .mapToLong(com.packmeter.domain.BillingLedger::getQty)
                .sum();
    }
}
