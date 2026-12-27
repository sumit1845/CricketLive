package com.cricketlive.exception;

import org.springframework.http.HttpStatus;
import java.util.List;

public class ApiException extends RuntimeException {
    private final HttpStatus status;
    private final String error;
    private final List<String> details;
    private final Long retryAfterSeconds;

    public ApiException(HttpStatus status, String error, String message) {
        this(status, error, message, List.of(), null);
    }

    public ApiException(HttpStatus status, String error, String message, List<String> details) {
        this(status, error, message, details, null);
    }

    public ApiException(HttpStatus status, String error, String message, List<String> details, Long retryAfterSeconds) {
        super(message);
        this.status = status;
        this.error = error;
        this.details = details == null ? List.of() : details;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public HttpStatus getStatus() { return status; }
    public String getError() { return error; }
    public List<String> getDetails() { return details; }
    public Long getRetryAfterSeconds() { return retryAfterSeconds; }
}
