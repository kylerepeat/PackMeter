package com.packmeter.web;

/** Thrown when a business rule is violated; mapped to HTTP 409. */
public class BillingConflictException extends RuntimeException {

    public BillingConflictException(String message) {
        super(message);
    }
}
