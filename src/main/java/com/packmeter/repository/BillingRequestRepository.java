package com.packmeter.repository;

import com.packmeter.domain.BillingRequest;
import com.packmeter.domain.BillingStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;

@Repository
public class BillingRequestRepository {

    private final JdbcTemplate jdbc;

    public BillingRequestRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final RowMapper<BillingRequest> MAPPER = (rs, n) -> {
        BillingRequest b = new BillingRequest();
        b.setId(rs.getLong("id"));
        b.setRequestId(rs.getString("request_id"));
        b.setAccountId(rs.getLong("account_id"));
        b.setEstimatedQty(rs.getLong("estimated_qty"));
        long finalQty = rs.getLong("final_qty");
        b.setFinalQty(rs.wasNull() ? null : finalQty);
        b.setStatus(BillingStatus.valueOf(rs.getString("status")));
        b.setFreezeAt(rs.getObject("freeze_at", OffsetDateTime.class));
        b.setExpireAt(rs.getObject("expire_at", OffsetDateTime.class));
        b.setSettleAt(rs.getObject("settle_at", OffsetDateTime.class));
        b.setReleaseAt(rs.getObject("release_at", OffsetDateTime.class));
        b.setCreatedAt(rs.getObject("created_at", OffsetDateTime.class));
        b.setUpdatedAt(rs.getObject("updated_at", OffsetDateTime.class));
        return b;
    };

    public BillingRequest findByRequestId(String requestId) {
        List<BillingRequest> list = jdbc.query(
                "SELECT * FROM billing_request WHERE request_id = ?", MAPPER, requestId);
        return list.isEmpty() ? null : list.get(0);
    }

    /** Row lock so only one transaction can drive a given request's state machine. */
    public BillingRequest lockByRequestId(String requestId) {
        List<BillingRequest> list = jdbc.query(
                "SELECT * FROM billing_request WHERE request_id = ? FOR UPDATE", MAPPER, requestId);
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * Insert a freeze request. Returns false when the requestId already exists
     * (concurrent idempotent replay), without raising a constraint violation,
     * so the calling transaction stays usable.
     */
    public boolean insertIfAbsent(BillingRequest b) {
        int rows = jdbc.update("""
                INSERT INTO billing_request
                    (request_id, account_id, estimated_qty, status, freeze_at, expire_at)
                VALUES (?, ?, ?, 'FROZEN', now(), ?)
                ON CONFLICT (request_id) DO NOTHING
                """,
                b.getRequestId(), b.getAccountId(), b.getEstimatedQty(), b.getExpireAt());
        return rows > 0;
    }

    public void markSettled(String requestId, long finalQty) {
        jdbc.update("""
                UPDATE billing_request
                SET status = 'SETTLED', final_qty = ?, settle_at = now(), updated_at = now()
                WHERE request_id = ?
                """, finalQty, requestId);
    }

    public void markReleased(String requestId) {
        jdbc.update("""
                UPDATE billing_request
                SET status = 'RELEASED', release_at = now(), updated_at = now()
                WHERE request_id = ?
                """, requestId);
    }

    /**
     * Expired FROZEN requests, oldest first, locked with SKIP LOCKED so parallel
     * sweeper instances never grab the same row.
     */
    public List<BillingRequest> lockExpiredFrozen(OffsetDateTime now, int limit) {
        return jdbc.query("""
                SELECT * FROM billing_request
                WHERE status = 'FROZEN' AND expire_at <= ?
                ORDER BY expire_at
                LIMIT ?
                FOR UPDATE SKIP LOCKED
                """, MAPPER, now, limit);
    }

    public List<BillingRequest> findByAccount(long accountId) {
        return jdbc.query(
                "SELECT * FROM billing_request WHERE account_id = ? ORDER BY id DESC LIMIT 100",
                MAPPER, accountId);
    }
}
