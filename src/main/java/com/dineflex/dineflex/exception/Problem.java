package com.dineflex.dineflex.exception;

import org.springframework.http.HttpStatus;

public final class Problem extends RuntimeException {
    private final HttpStatus status;

    private Problem(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus status() { return status; }
    public static Problem missing() { return new Problem(HttpStatus.NOT_FOUND, "Resource unavailable."); }
    public static Problem denied() { return new Problem(HttpStatus.FORBIDDEN, "Access is unavailable."); }
    public static Problem conflict(String message) { return new Problem(HttpStatus.CONFLICT, message); }
    public static Problem invalid(String message) { return new Problem(HttpStatus.BAD_REQUEST, message); }
}
