package com.packmeter.domain;

/**
 * Split-ledger action types.
 *
 * FREEZE         hold qty on packages (available -> frozen)
 * SETTLE_CONSUME turn frozen qty into real consumption (frozen -> gone)
 * SETTLE_REFUND  unused frozen qty returned to its original package (frozen -> available)
 * EXTRA_DEDUCT   overage beyond the freeze, deducted live by priority
 * TIMEOUT_RELEASE sweeper returns an expired freeze
 * MANUAL_RELEASE  explicit release of a freeze
 */
public enum LedgerAction {
    FREEZE,
    SETTLE_CONSUME,
    SETTLE_REFUND,
    EXTRA_DEDUCT,
    TIMEOUT_RELEASE,
    MANUAL_RELEASE
}
