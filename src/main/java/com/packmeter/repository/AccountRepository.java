package com.packmeter.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class AccountRepository {

    private final JdbcTemplate jdbc;

    public AccountRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final RowMapper<Long> ID_MAPPER = (rs, n) -> rs.getLong("id");

    public long insert(String accountName) {
        Long id = jdbc.queryForObject(
                "INSERT INTO account (account_name) VALUES (?) RETURNING id", Long.class, accountName);
        return id == null ? 0L : id;
    }

    public boolean exists(long accountId) {
        Long cnt = jdbc.queryForObject(
                "SELECT COUNT(*) FROM account WHERE id = ?", Long.class, accountId);
        return cnt != null && cnt > 0;
    }

    public List<Long> findAllIds() {
        return jdbc.query("SELECT id FROM account ORDER BY id", ID_MAPPER);
    }
}
