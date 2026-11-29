package com.finguard.payment;

import org.springframework.stereotype.Component;
import java.util.Map;
import java.util.Set;

@Component
public class PaymentStateMachine {

    private static final Map<PaymentState, Set<PaymentState>> ALLOWED = Map.of(
        PaymentState.CREATED, Set.of(PaymentState.AWAITING_PAYMENT, PaymentState.CANCELLED),
        PaymentState.AWAITING_PAYMENT, Set.of(PaymentState.PAID, PaymentState.FAILED, PaymentState.EXPIRED, PaymentState.CANCELLED),
        PaymentState.PAID, Set.of(PaymentState.CONVERTING),
        PaymentState.CONVERTING, Set.of(PaymentState.USDC_ALLOCATED, PaymentState.CHAIN_FAILED),
        PaymentState.USDC_ALLOCATED, Set.of(PaymentState.CHAIN_SUBMITTED, PaymentState.CHAIN_FAILED),
        PaymentState.CHAIN_SUBMITTED, Set.of(PaymentState.COMPLETED, PaymentState.CHAIN_FAILED),
        PaymentState.CHAIN_FAILED, Set.of(PaymentState.CHAIN_SUBMITTED)
    );

    public void assertTransition(PaymentState from, PaymentState to) {
        Set<PaymentState> nextStates = ALLOWED.getOrDefault(from, Set.of());
        if (!nextStates.contains(to)) {
            throw new IllegalStateException("Invalid payment state transition: " + from + " -> " + to);
        }
    }
}
