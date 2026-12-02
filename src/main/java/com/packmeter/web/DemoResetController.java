package com.packmeter.web;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Demo-only helper: truncates all billing data and re-runs the seed script contents
 * in-process so the playground can start from a clean slate without a restart.
 */
@RestController
@RequestMapping("/api/demo")
public class DemoResetController {

    private final JdbcTemplate jdbc;

    public DemoResetController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostMapping("/reset")
    public Map<String, Object> reset() {
        jdbc.execute("TRUNCATE billing_ledger, billing_request, resource_package, account RESTART IDENTITY CASCADE");

        jdbc.update("INSERT INTO account (id, account_name) VALUES (1001, '演示企业 Acme')");
        jdbc.execute("SELECT setval(pg_get_serial_sequence('account','id'), 1001)");

        jdbc.update("""
                INSERT INTO resource_package
                    (id, account_id, package_type, total_balance, available_balance, credit_limit, expire_at)
                VALUES (2001, 1001, 'FREE_TRIAL', 100, 100, 0, now() + INTERVAL '7 days')
                """);
        jdbc.update("""
                INSERT INTO resource_package
                    (id, account_id, package_type, total_balance, available_balance, credit_limit, expire_at)
                VALUES (2002, 1001, 'PROMO', 60, 60, 0, now() + INTERVAL '1 day')
                """);
        jdbc.update("""
                INSERT INTO resource_package
                    (id, account_id, package_type, total_balance, available_balance, credit_limit, expire_at)
                VALUES (2003, 1001, 'PROMO', 200, 200, 0, now() + INTERVAL '30 days')
                """);
        jdbc.update("""
                INSERT INTO resource_package
                    (id, account_id, package_type, total_balance, available_balance, credit_limit)
                VALUES (2004, 1001, 'PERMANENT', 500, 500, 0)
                """);
        jdbc.update("""
                INSERT INTO resource_package
                    (id, account_id, package_type, total_balance, available_balance, credit_limit)
                VALUES (2005, 1001, 'POSTPAID', 1000, 1000, 1000)
                """);
        jdbc.execute("SELECT setval(pg_get_serial_sequence('resource_package','id'), 2005)");

        return Map.of("reset", true, "accountId", 1001);
    }
}
