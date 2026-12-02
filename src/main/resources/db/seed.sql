-- Demo seed data. Idempotent so restarts and repeated test context boots do not duplicate it.
INSERT INTO account (id, account_name)
VALUES (1001, '演示企业 Acme')
ON CONFLICT (id) DO NOTHING;
SELECT setval(pg_get_serial_sequence('account', 'id'), GREATEST((SELECT MAX(id) FROM account), 1001));

-- 1) free trial: 100 calls, expires in 7 days
INSERT INTO resource_package (id, account_id, package_type, total_balance, available_balance, credit_limit, expire_at)
VALUES (2001, 1001, 'FREE_TRIAL', 100, 100, 0, now() + INTERVAL '7 days')
ON CONFLICT (id) DO NOTHING;

-- 2) promo package expiring soon (1 day): 60 calls, must be deducted first among promos
INSERT INTO resource_package (id, account_id, package_type, total_balance, available_balance, credit_limit, expire_at)
VALUES (2002, 1001, 'PROMO', 60, 60, 0, now() + INTERVAL '1 day')
ON CONFLICT (id) DO NOTHING;

-- 3) promo package expiring later (30 days): 200 calls
INSERT INTO resource_package (id, account_id, package_type, total_balance, available_balance, credit_limit, expire_at)
VALUES (2003, 1001, 'PROMO', 200, 200, 0, now() + INTERVAL '30 days')
ON CONFLICT (id) DO NOTHING;

-- 4) permanent balance: 500 calls, never expires
INSERT INTO resource_package (id, account_id, package_type, total_balance, available_balance, credit_limit)
VALUES (2004, 1001, 'PERMANENT', 500, 500, 0)
ON CONFLICT (id) DO NOTHING;

-- 5) postpaid with a credit limit of 1000 calls
INSERT INTO resource_package (id, account_id, package_type, total_balance, available_balance, credit_limit)
VALUES (2005, 1001, 'POSTPAID', 1000, 1000, 1000)
ON CONFLICT (id) DO NOTHING;

SELECT setval(pg_get_serial_sequence('resource_package', 'id'),
              GREATEST((SELECT MAX(id) FROM resource_package), 2005));
