package com.neurobyte.ratelimiter.exception;

public class MissingUserIdentityException extends RuntimeException {
    public MissingUserIdentityException() {
        super("Authentication is required to evaluate a matching USER-scoped rule");
    }
}
