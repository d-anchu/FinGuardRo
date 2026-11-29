package com.finguard.payment;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Component
public class PaymentExpiryJob {

    private final PaymentRepository paymentRepository;

    public PaymentExpiryJob(PaymentRepository paymentRepository) {
        this.paymentRepository = paymentRepository;
    }

    @Scheduled(fixedDelay = 30000) // Runs every 30 seconds
    @Transactional
    public void expireStalePayments() {
        List<Payment> expired = paymentRepository.findByStatusAndExpiresAtBefore(
            PaymentState.AWAITING_PAYMENT,
            Instant.now()
        );
        for (Payment p : expired) {
            p.setStatus(PaymentState.EXPIRED);
        }
        if (!expired.isEmpty()) {
            paymentRepository.saveAll(expired);
        }
    }
}