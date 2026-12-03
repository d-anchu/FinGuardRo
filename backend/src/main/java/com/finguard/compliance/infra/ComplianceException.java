package com.finguard.compliance.infra;

import org.springframework.http.HttpStatus;

import java.util.Map;

public class ComplianceException extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final Map<String, String> fieldErrors;

    public ComplianceException(HttpStatus status, String code, String message) {
        this(status, code, message, Map.of());
    }

    public ComplianceException(HttpStatus status, String code, String message, Map<String, String> fieldErrors) {
        super(message);
        this.status = status;
        this.code = code;
        this.fieldErrors = fieldErrors;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }
    public Map<String, String> fieldErrors() { return fieldErrors; }

    public static ComplianceException notFound(String what) {
        return new ComplianceException(HttpStatus.NOT_FOUND, "NOT_FOUND", what + " not found");
    }
    public static ComplianceException conflict(String code, String msg) {
        return new ComplianceException(HttpStatus.CONFLICT, code, msg);
    }
    public static ComplianceException bad(String code, String msg) {
        return new ComplianceException(HttpStatus.BAD_REQUEST, code, msg);
    }
}
