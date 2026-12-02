package com.packmeter.web;

/** Thrown when a referenced account/package/request does not exist; mapped to HTTP 404. */
public class NotFoundException extends RuntimeException {

    public NotFoundException(String message) {
        super(message);
    }
}
