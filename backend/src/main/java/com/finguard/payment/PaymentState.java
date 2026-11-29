package com.finguard.payment;

public enum PaymentState {
    CREATED,
    AWAITING_PAYMENT,
    PAID,
    CONVERTING,
    USDC_ALLOCATED,
    CHAIN_SUBMITTED,
    COMPLETED,
    CHAIN_FAILED,
    FAILED,
    EXPIRED,
    CANCELLED
}
