-- PackMeter billing schema. Idempotent: safe to execute on every startup.

CREATE TABLE IF NOT EXISTS account (
    id          BIGSERIAL    PRIMARY KEY,
    account_name VARCHAR(128) NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- A resource package owned by an account.
-- Prepaid packages (FREE_TRIAL / PROMO / PERMANENT): total_balance is the granted quota,
--   available_balance = total - consumed - frozen.
-- Postpaid package: total_balance = credit_limit, postpaid_used tracks consumed credit,
--   available_balance = credit_limit - postpaid_used - frozen.
CREATE TABLE IF NOT EXISTS resource_package (
    id              BIGSERIAL    PRIMARY KEY,
    account_id      BIGINT       NOT NULL REFERENCES account(id),
    package_type    VARCHAR(16)  NOT NULL,
    total_balance   BIGINT       NOT NULL,
    available_balance BIGINT     NOT NULL,
    frozen_balance  BIGINT       NOT NULL DEFAULT 0,
    postpaid_used   BIGINT       NOT NULL DEFAULT 0,
    credit_limit    BIGINT       NOT NULL DEFAULT 0,
    expire_at       TIMESTAMPTZ,
    status          VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT chk_pkg_type CHECK (
        package_type IN ('FREE_TRIAL', 'PROMO', 'PERMANENT', 'POSTPAID')
    ),
    CONSTRAINT chk_pkg_status CHECK (status IN ('ACTIVE', 'EXHAUSTED', 'EXPIRED')),
    CONSTRAINT chk_pkg_balances CHECK (
        available_balance >= 0
        AND frozen_balance >= 0
        AND frozen_balance <= total_balance
        AND postpaid_used >= 0
        AND postpaid_used <= credit_limit
        AND available_balance + frozen_balance <= total_balance
    )
);
CREATE INDEX IF NOT EXISTS idx_pkg_account ON resource_package(account_id);

-- Two-phase billing request, keyed by the caller-supplied idempotent request_id.
CREATE TABLE IF NOT EXISTS billing_request (
    id            BIGSERIAL    PRIMARY KEY,
    request_id    VARCHAR(64)  NOT NULL UNIQUE,
    account_id    BIGINT       NOT NULL REFERENCES account(id),
    estimated_qty BIGINT       NOT NULL,
    final_qty     BIGINT,
    status        VARCHAR(16)  NOT NULL,
    freeze_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    expire_at     TIMESTAMPTZ  NOT NULL,
    settle_at     TIMESTAMPTZ,
    release_at    TIMESTAMPTZ,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT chk_req_status CHECK (status IN ('FROZEN', 'SETTLED', 'RELEASED')),
    CONSTRAINT chk_req_qty CHECK (
        estimated_qty >= 0 AND (final_qty IS NULL OR final_qty >= 0)
    )
);
CREATE INDEX IF NOT EXISTS idx_req_account ON billing_request(account_id);
CREATE INDEX IF NOT EXISTS idx_req_status_expire ON billing_request(status, expire_at);

-- Split-level ledger: one row per (request, package, action).
-- The unique constraint is the database-level idempotency guard.
CREATE TABLE IF NOT EXISTS billing_ledger (
    id              BIGSERIAL    PRIMARY KEY,
    request_id      VARCHAR(64)  NOT NULL,
    account_id      BIGINT       NOT NULL,
    package_id      BIGINT       NOT NULL,
    action          VARCHAR(24)  NOT NULL,
    qty             BIGINT       NOT NULL CHECK (qty > 0),
    available_after BIGINT       NOT NULL,
    frozen_after    BIGINT       NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_ledger_idem UNIQUE (request_id, action, package_id),
    CONSTRAINT chk_ledger_action CHECK (
        action IN (
            'FREEZE', 'SETTLE_CONSUME', 'SETTLE_REFUND',
            'EXTRA_DEDUCT', 'TIMEOUT_RELEASE', 'MANUAL_RELEASE'
        )
    )
);
CREATE INDEX IF NOT EXISTS idx_ledger_request ON billing_ledger(request_id);
CREATE INDEX IF NOT EXISTS idx_ledger_account_day ON billing_ledger(account_id, created_at);
