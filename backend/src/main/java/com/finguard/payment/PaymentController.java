package com.finguard.payment;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/payments")
public class PaymentController {

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @PostMapping
    public ResponseEntity<PaymentService.PaymentResponse> createPayment(
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        @RequestBody PaymentService.CreatePaymentRequest request,
        Authentication auth
    ) {
        UUID userId = UUID.fromString(auth.getName());
        PaymentService.PaymentResponse response = paymentService.initiate(userId, idempotencyKey, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/{id}")
    public PaymentService.PaymentResponse getPayment(@PathVariable UUID id, Authentication auth) {
        UUID userId = UUID.fromString(auth.getName());
        return paymentService.getPayment(id, userId);
    }

    @GetMapping
    public List<PaymentService.PaymentResponse> listPayments(Authentication auth) {
        UUID userId = UUID.fromString(auth.getName());
        return paymentService.listUserPayments(userId);
    }

    @PostMapping("/{id}/cancel")
    public PaymentService.PaymentResponse cancelPayment(@PathVariable UUID id, Authentication auth) {
        UUID userId = UUID.fromString(auth.getName());
        return paymentService.cancelPayment(id, userId);
    }
}