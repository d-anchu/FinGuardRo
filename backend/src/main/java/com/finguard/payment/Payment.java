package com.finguard.payment;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payments")
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, unique = true, length = 24)
    private String reference; // e.g., PAY-8F3A21

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "kyc_case_id", nullable = false)
    private UUID kycCaseId;

    @Column(name = "kyc_approved_at", nullable = false)
    private Instant kycApprovedAt;

    @Column(name = "amount_paise", nullable = false)
    private long amountPaise;

    @Column(nullable = false, length = 3)
    private String currency = "INR";

    @Column(length = 80)
    private String purpose;

    @Column(name = "payment_method", nullable = false, length = 20)
    private String paymentMethod; // MOCK_QR | RAZORPAY_TEST

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PaymentState status;

    @Column(name = "idempotency_key", nullable = false, length = 64)
    private String idempotencyKey;

    @Column(name = "gateway_ref", length = 80)
    private String gatewayRef;

    @Column(name = "mock_token", unique = true, length = 32)
    private String mockToken;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "fx_quote_id")
    private UUID fxQuoteId;

    @Column(name = "wallet_address", nullable = false, length = 42)
    private String walletAddress;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "paid_at")
    private Instant paidAt;

    // Getters and Setters
    public UUID getId() { return id; }
    public String getReference() { return reference; }
    public void setReference(String reference) { this.reference = reference; }
    public UUID getUserId() { return userId; }
    public void setUserId(UUID userId) { this.userId = userId; }
    public UUID getKycCaseId() { return kycCaseId; }
    public void setKycCaseId(UUID kycCaseId) { this.kycCaseId = kycCaseId; }
    public Instant getKycApprovedAt() { return kycApprovedAt; }
    public void setKycApprovedAt(Instant kycApprovedAt) { this.kycApprovedAt = kycApprovedAt; }
    public long getAmountPaise() { return amountPaise; }
    public void setAmountPaise(long amountPaise) { this.amountPaise = amountPaise; }
    public String getCurrency() { return currency; }
    public String getPurpose() { return purpose; }
    public void setPurpose(String purpose) { this.purpose = purpose; }
    public String getPaymentMethod() { return paymentMethod; }
    public void setPaymentMethod(String paymentMethod) { this.paymentMethod = paymentMethod; }
    public PaymentState getStatus() { return status; }
    public void setStatus(PaymentState status) { this.status = status; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
    public String getGatewayRef() { return gatewayRef; }
    public void setGatewayRef(String gatewayRef) { this.gatewayRef = gatewayRef; }
    public String getMockToken() { return mockToken; }
    public void setMockToken(String mockToken) { this.mockToken = mockToken; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
    public UUID getFxQuoteId() { return fxQuoteId; }
    public void setFxQuoteId(UUID fxQuoteId) { this.fxQuoteId = fxQuoteId; }
    public String getWalletAddress() { return walletAddress; }
    public void setWalletAddress(String walletAddress) { this.walletAddress = walletAddress; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getPaidAt() { return paidAt; }
    public void setPaidAt(Instant paidAt) { this.paidAt = paidAt; }
}