package com.finguard.common;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.FORBIDDEN)
public class KycRequiredException extends RuntimeException {
    public KycRequiredException(String currentState) {
        super("KYC_REQUIRED: Complete KYC before paying (current state: " + currentState + ")");
    }
}