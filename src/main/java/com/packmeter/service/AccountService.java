package com.packmeter.service;

import com.packmeter.domain.PackageType;
import com.packmeter.domain.ResourcePackage;
import com.packmeter.repository.AccountRepository;
import com.packmeter.repository.PackageRepository;
import com.packmeter.web.BillingConflictException;
import com.packmeter.web.NotFoundException;
import com.packmeter.web.dto.CreatePackageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;

@Service
public class AccountService {

    private final AccountRepository accountRepo;
    private final PackageRepository packageRepo;

    public AccountService(AccountRepository accountRepo, PackageRepository packageRepo) {
        this.accountRepo = accountRepo;
        this.packageRepo = packageRepo;
    }

    public long createAccount(String name) {
        return accountRepo.insert(name);
    }

    @Transactional
    public long createPackage(CreatePackageRequest req) {
        if (!accountRepo.exists(req.accountId())) {
            throw new NotFoundException("unknown accountId: " + req.accountId());
        }
        PackageType type;
        try {
            type = PackageType.valueOf(req.packageType());
        } catch (IllegalArgumentException e) {
            throw new BillingConflictException("unknown packageType: " + req.packageType());
        }

        ResourcePackage p = new ResourcePackage();
        p.setAccountId(req.accountId());
        p.setPackageType(type);
        p.setTotalBalance(req.totalBalance());
        p.setAvailableBalance(req.totalBalance());

        if (type == PackageType.POSTPAID) {
            long limit = req.creditLimit() != null ? req.creditLimit() : req.totalBalance();
            if (limit <= 0) {
                throw new BillingConflictException("postpaid credit limit must be positive");
            }
            p.setCreditLimit(limit);
            // total/available represent remaining credit headroom for a postpaid package.
            p.setTotalBalance(limit);
            p.setAvailableBalance(limit);
        }
        if (req.expireAtEpochSecond() != null) {
            p.setExpireAt(OffsetDateTime.ofInstant(
                    java.time.Instant.ofEpochSecond(req.expireAtEpochSecond()),
                    java.time.ZoneOffset.UTC));
        }
        return packageRepo.insert(p);
    }
}
