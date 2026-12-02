package com.packmeter.domain;

import java.time.OffsetDateTime;

public class BillingLedger {

    private Long id;
    private String requestId;
    private Long accountId;
    private Long packageId;
    private LedgerAction action;
    private long qty;
    private long availableAfter;
    private long frozenAfter;
    private OffsetDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getRequestId() { return requestId; }
    public void setRequestId(String requestId) { this.requestId = requestId; }

    public Long getAccountId() { return accountId; }
    public void setAccountId(Long accountId) { this.accountId = accountId; }

    public Long getPackageId() { return packageId; }
    public void setPackageId(Long packageId) { this.packageId = packageId; }

    public LedgerAction getAction() { return action; }
    public void setAction(LedgerAction action) { this.action = action; }

    public long getQty() { return qty; }
    public void setQty(long qty) { this.qty = qty; }

    public long getAvailableAfter() { return availableAfter; }
    public void setAvailableAfter(long availableAfter) { this.availableAfter = availableAfter; }

    public long getFrozenAfter() { return frozenAfter; }
    public void setFrozenAfter(long frozenAfter) { this.frozenAfter = frozenAfter; }

    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime createdAt) { this.createdAt = createdAt; }
}
