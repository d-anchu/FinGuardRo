package com.finguard.compliance.infra;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;

/** Consistent JSON errors for the compliance endpoints only. */
@RestControllerAdvice(basePackages = "com.finguard.compliance")
public class ComplianceExceptionHandler {

    @ExceptionHandler(ComplianceException.class)
    public ResponseEntity<Map<String, Object>> handle(ComplianceException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", e.code());
        body.put("message", e.getMessage());
        if (!e.fieldErrors().isEmpty()) body.put("fieldErrors", e.fieldErrors());
        return ResponseEntity.status(e.status()).body(body);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> tooLarge(MaxUploadSizeExceededException e) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
            .body(Map.of("code", "FILE_TOO_LARGE", "message", "File exceeds the upload limit"));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> statusError(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode())
            .body(Map.of("code", "KYC_BUNDLE_ERROR", "message", String.valueOf(e.getReason())));
    }
}
