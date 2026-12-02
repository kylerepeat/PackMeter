package com.packmeter.repository;

import com.packmeter.domain.BillingLedger;
import com.packmeter.domain.LedgerAction;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;

@Repository
public class LedgerRepository {

    private final JdbcTemplate jdbc;

    public LedgerRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Exposed for test cleanup. */
    public JdbcTemplate getJdbc() {
        return jdbc;
    }

    private static final RowMapper<BillingLedger> MAPPER = (rs, n) -> {
        BillingLedger l = new BillingLedger();
        l.setId(rs.getLong("id"));
        l.setRequestId(rs.getString("request_id"));
        l.setAccountId(rs.getLong("account_id"));
        l.setPackageId(rs.getLong("package_id"));
        l.setAction(LedgerAction.valueOf(rs.getString("action")));
        l.setQty(rs.getLong("qty"));
        l.setAvailableAfter(rs.getLong("available_after"));
        l.setFrozenAfter(rs.getLong("frozen_after"));
        l.setCreatedAt(rs.getObject("created_at", OffsetDateTime.class));
        return l;
    };

    /**
     * Append a split ledger row. The UNIQUE(request_id, action, package_id) constraint
     * is the hard idempotency guard even if two transactions race past the service check.
     */
    public void insert(BillingLedger l) {
        try {
            jdbc.update("""
                    INSERT INTO billing_ledger
                        (request_id, account_id, package_id, action, qty, available_after, frozen_after)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """,
                    l.getRequestId(), l.getAccountId(), l.getPackageId(), l.getAction().name(),
                    l.getQty(), l.getAvailableAfter(), l.getFrozenAfter());
        } catch (DuplicateKeyException e) {
            // Idempotent replay: the same (request, action, package) split already exists.
            throw new DuplicateLedgerEntryException(l.getRequestId(), l.getAction(), l.getPackageId());
        }
    }

    public List<BillingLedger> findByRequestId(String requestId) {
        return jdbc.query(
                "SELECT * FROM billing_ledger WHERE request_id = ? ORDER BY id", MAPPER, requestId);
    }

    public long sumQtyByAction(long accountId, LedgerAction action,
                               OffsetDateTime from, OffsetDateTime to) {
        Long v = jdbc.queryForObject("""
                SELECT COALESCE(SUM(qty), 0) FROM billing_ledger
                WHERE account_id = ? AND action = ? AND created_at >= ? AND created_at < ?
                """, Long.class, accountId, action.name(), from, to);
        return v == null ? 0L : v;
    }

    public long sumQtyByAction(long accountId, LedgerAction action) {
        Long v = jdbc.queryForObject("""
                SELECT COALESCE(SUM(qty), 0) FROM billing_ledger
                WHERE account_id = ? AND action = ?
                """, Long.class, accountId, action.name());
        return v == null ? 0L : v;
    }

    public long sumQtyByActionAndPackage(long accountId, long packageId, LedgerAction action) {
        Long v = jdbc.queryForObject("""
                SELECT COALESCE(SUM(qty), 0) FROM billing_ledger
                WHERE account_id = ? AND package_id = ? AND action = ?
                """, Long.class, accountId, packageId, action.name());
        return v == null ? 0L : v;
    }

    public List<BillingLedger> findByAccountAndDay(long accountId,
                                                   OffsetDateTime from, OffsetDateTime to) {
        return jdbc.query("""
                SELECT * FROM billing_ledger
                WHERE account_id = ? AND created_at >= ? AND created_at < ?
                ORDER BY id
                """, MAPPER, accountId, from, to);
    }

    public static class DuplicateLedgerEntryException extends RuntimeException {
        public DuplicateLedgerEntryException(String requestId, LedgerAction action, Long packageId) {
            super("duplicate ledger entry: requestId=" + requestId
                    + ", action=" + action + ", packageId=" + packageId);
        }
    }
}
