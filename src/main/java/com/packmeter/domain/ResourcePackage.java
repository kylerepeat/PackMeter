package com.packmeter.domain;

import java.time.OffsetDateTime;

public class ResourcePackage {

    private Long id;
    private Long accountId;
    private PackageType packageType;
    private long totalBalance;
    private long availableBalance;
    private long frozenBalance;
    private long postpaidUsed;
    private long creditLimit;
    private OffsetDateTime expireAt;
    private PackageStatus status;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getAccountId() { return accountId; }
    public void setAccountId(Long accountId) { this.accountId = accountId; }

    public PackageType getPackageType() { return packageType; }
    public void setPackageType(PackageType packageType) { this.packageType = packageType; }

    public long getTotalBalance() { return totalBalance; }
    public void setTotalBalance(long totalBalance) { this.totalBalance = totalBalance; }

    public long getAvailableBalance() { return availableBalance; }
    public void setAvailableBalance(long availableBalance) { this.availableBalance = availableBalance; }

    public long getFrozenBalance() { return frozenBalance; }
    public void setFrozenBalance(long frozenBalance) { this.frozenBalance = frozenBalance; }

    public long getPostpaidUsed() { return postpaidUsed; }
    public void setPostpaidUsed(long postpaidUsed) { this.postpaidUsed = postpaidUsed; }

    public long getCreditLimit() { return creditLimit; }
    public void setCreditLimit(long creditLimit) { this.creditLimit = creditLimit; }

    public OffsetDateTime getExpireAt() { return expireAt; }
    public void setExpireAt(OffsetDateTime expireAt) { this.expireAt = expireAt; }

    public PackageStatus getStatus() { return status; }
    public void setStatus(PackageStatus status) { this.status = status; }

    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime createdAt) { this.createdAt = createdAt; }

    public OffsetDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(OffsetDateTime updatedAt) { this.updatedAt = updatedAt; }
}
