package com.packmeter.domain;

import java.time.OffsetDateTime;

public class BillingRequest {

    private Long id;
    private String requestId;
    private Long accountId;
    private long estimatedQty;
    private Long finalQty;
    private BillingStatus status;
    private OffsetDateTime freezeAt;
    private OffsetDateTime expireAt;
    private OffsetDateTime settleAt;
    private OffsetDateTime releaseAt;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getRequestId() { return requestId; }
    public void setRequestId(String requestId) { this.requestId = requestId; }

    public Long getAccountId() { return accountId; }
    public void setAccountId(Long accountId) { this.accountId = accountId; }

    public long getEstimatedQty() { return estimatedQty; }
    public void setEstimatedQty(long estimatedQty) { this.estimatedQty = estimatedQty; }

    public Long getFinalQty() { return finalQty; }
    public void setFinalQty(Long finalQty) { this.finalQty = finalQty; }

    public BillingStatus getStatus() { return status; }
    public void setStatus(BillingStatus status) { this.status = status; }

    public OffsetDateTime getFreezeAt() { return freezeAt; }
    public void setFreezeAt(OffsetDateTime freezeAt) { this.freezeAt = freezeAt; }

    public OffsetDateTime getExpireAt() { return expireAt; }
    public void setExpireAt(OffsetDateTime expireAt) { this.expireAt = expireAt; }

    public OffsetDateTime getSettleAt() { return settleAt; }
    public void setSettleAt(OffsetDateTime settleAt) { this.settleAt = settleAt; }

    public OffsetDateTime getReleaseAt() { return releaseAt; }
    public void setReleaseAt(OffsetDateTime releaseAt) { this.releaseAt = releaseAt; }

    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime createdAt) { this.createdAt = createdAt; }

    public OffsetDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(OffsetDateTime updatedAt) { this.updatedAt = updatedAt; }
}
