package com.packmeter.repository;

import com.packmeter.domain.ResourcePackage;
import com.packmeter.domain.PackageStatus;
import com.packmeter.domain.PackageType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;

@Repository
public class PackageRepository {

    private final JdbcTemplate jdbc;

    public PackageRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final RowMapper<ResourcePackage> MAPPER = (rs, n) -> {
        ResourcePackage p = new ResourcePackage();
        p.setId(rs.getLong("id"));
        p.setAccountId(rs.getLong("account_id"));
        p.setPackageType(PackageType.valueOf(rs.getString("package_type")));
        p.setTotalBalance(rs.getLong("total_balance"));
        p.setAvailableBalance(rs.getLong("available_balance"));
        p.setFrozenBalance(rs.getLong("frozen_balance"));
        p.setPostpaidUsed(rs.getLong("postpaid_used"));
        p.setCreditLimit(rs.getLong("credit_limit"));
        p.setExpireAt(rs.getObject("expire_at", OffsetDateTime.class));
        p.setStatus(PackageStatus.valueOf(rs.getString("status")));
        p.setCreatedAt(rs.getObject("created_at", OffsetDateTime.class));
        p.setUpdatedAt(rs.getObject("updated_at", OffsetDateTime.class));
        return p;
    };

    /**
     * Lock the account's usable packages in a deterministic order.
     * Ordering is the deduction priority:
     * type ordinal (FREE_TRIAL -> PROMO -> PERMANENT -> POSTPAID),
     * then PROMO rows by earliest expiry (near-expiry first), then id.
     * FOR UPDATE blocks concurrent transactions on the same rows until commit,
     * which is the core guarantee that balances can never go negative.
     */
    public List<ResourcePackage> lockUsablePackages(long accountId, OffsetDateTime now) {
        String sql = """
                SELECT * FROM resource_package
                WHERE account_id = ?
                  AND status = 'ACTIVE'
                  AND (expire_at IS NULL OR expire_at > ?)
                  AND available_balance > 0
                ORDER BY
                    CASE package_type
                        WHEN 'FREE_TRIAL' THEN 0
                        WHEN 'PROMO' THEN 1
                        WHEN 'PERMANENT' THEN 2
                        WHEN 'POSTPAID' THEN 3
                    END,
                    expire_at ASC NULLS LAST,
                    id ASC
                FOR UPDATE
                """;
        return jdbc.query(sql, MAPPER, accountId, now);
    }

    public List<ResourcePackage> findByAccount(long accountId) {
        return jdbc.query("SELECT * FROM resource_package WHERE account_id = ? ORDER BY id", MAPPER, accountId);
    }

    public ResourcePackage findById(long packageId) {
        List<ResourcePackage> list = jdbc.query(
                "SELECT * FROM resource_package WHERE id = ?", MAPPER, packageId);
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * Freeze qty: move from available to frozen.
     * The WHERE clause makes the update conditional on sufficient balance;
     * zero rows affected means the package changed and the caller must re-read / fail.
     */
    public int freeze(ResourcePackage p, long qty) {
        String sql = """
                UPDATE resource_package
                SET available_balance = available_balance - ?,
                    frozen_balance = frozen_balance + ?,
                    status = CASE WHEN available_balance - ? = 0 AND frozen_balance + ? = total_balance
                                  THEN 'EXHAUSTED' ELSE status END,
                    updated_at = now()
                WHERE id = ? AND available_balance >= ?
                """;
        return jdbc.update(sql, qty, qty, qty, qty, p.getId(), qty);
    }

    /**
     * Consume frozen qty (frozen -> gone). Postpaid also accumulates postpaid_used.
     */
    public int consumeFrozen(ResourcePackage p, long qty) {
        String sql;
        if (p.getPackageType() == PackageType.POSTPAID) {
            sql = """
                    UPDATE resource_package
                    SET total_balance = total_balance - ?,
                        frozen_balance = frozen_balance - ?,
                        postpaid_used = postpaid_used + ?,
                        status = CASE WHEN available_balance = 0 AND frozen_balance - ? = 0
                                      THEN 'EXHAUSTED' ELSE status END,
                        updated_at = now()
                    WHERE id = ? AND frozen_balance >= ?
                      AND postpaid_used + ? <= credit_limit
                    """;
            return jdbc.update(sql, qty, qty, qty, qty, p.getId(), qty, qty);
        }
        sql = """
                UPDATE resource_package
                SET total_balance = total_balance - ?,
                    frozen_balance = frozen_balance - ?,
                    status = CASE WHEN available_balance = 0 AND frozen_balance - ? = 0
                                  THEN 'EXHAUSTED' ELSE status END,
                    updated_at = now()
                WHERE id = ? AND frozen_balance >= ?
                """;
        return jdbc.update(sql, qty, qty, qty, p.getId(), qty);
    }

    /** Return frozen qty back to available (settlement under-use or release). */
    public int unfreeze(ResourcePackage p, long qty) {
        String sql = """
                UPDATE resource_package
                SET frozen_balance = frozen_balance - ?,
                    available_balance = available_balance + ?,
                    status = CASE WHEN status = 'EXHAUSTED' THEN 'ACTIVE' ELSE status END,
                    updated_at = now()
                WHERE id = ? AND frozen_balance >= ?
                """;
        return jdbc.update(sql, qty, qty, p.getId(), qty);
    }

    /**
     * Live deduction of overage (no prior freeze). Prepaid draws available balance;
     * postpaid draws available headroom and books postpaid_used against the credit limit.
     */
    public int deductLive(ResourcePackage p, long qty) {
        String sql;
        if (p.getPackageType() == PackageType.POSTPAID) {
            sql = """
                    UPDATE resource_package
                    SET total_balance = total_balance - ?,
                        available_balance = available_balance - ?,
                        postpaid_used = postpaid_used + ?,
                        status = CASE WHEN available_balance - ? = 0 AND frozen_balance = 0
                                      THEN 'EXHAUSTED' ELSE status END,
                        updated_at = now()
                    WHERE id = ? AND available_balance >= ?
                      AND postpaid_used + ? <= credit_limit
                    """;
            return jdbc.update(sql, qty, qty, qty, qty, p.getId(), qty, qty);
        }
        sql = """
                UPDATE resource_package
                SET total_balance = total_balance - ?,
                    available_balance = available_balance - ?,
                    status = CASE WHEN available_balance - ? = 0 AND frozen_balance = 0
                                  THEN 'EXHAUSTED' ELSE status END,
                    updated_at = now()
                WHERE id = ? AND available_balance >= ?
                """;
        return jdbc.update(sql, qty, qty, qty, p.getId(), qty);
    }

    public long insert(ResourcePackage p) {
        String sql = """
                INSERT INTO resource_package
                    (account_id, package_type, total_balance, available_balance, frozen_balance,
                     postpaid_used, credit_limit, expire_at, status)
                VALUES (?, ?, ?, ?, 0, 0, ?, ?, 'ACTIVE')
                RETURNING id
                """;
        Long id = jdbc.queryForObject(sql, Long.class,
                p.getAccountId(),
                p.getPackageType().name(),
                p.getTotalBalance(),
                p.getAvailableBalance(),
                p.getCreditLimit(),
                p.getExpireAt());
        p.setId(id);
        return id;
    }
}
