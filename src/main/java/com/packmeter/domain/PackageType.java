package com.packmeter.domain;

/**
 * Deduction priority order (ordinal is the sort key, lower first):
 * 1. FREE_TRIAL - free trial quota
 * 2. PROMO       - activity packages, near-expiry first within the type
 * 3. PERMANENT   - permanent balance, never expires
 * 4. POSTPAID    - pay-as-you-go, bounded by credit limit
 */
public enum PackageType {
    FREE_TRIAL,
    PROMO,
    PERMANENT,
    POSTPAID
}
