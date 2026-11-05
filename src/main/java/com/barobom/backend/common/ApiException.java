package com.barobom.backend.common;

import org.springframework.http.HttpStatus;

/** Carries an explicitly safe, public error message across the service boundary. */
public class ApiException extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    public ApiException(HttpStatus status, String code, String message) {
        super(message); this.status = status; this.code = code;
    }
    public HttpStatus status() { return status; }
    public String code() { return code; }
}
