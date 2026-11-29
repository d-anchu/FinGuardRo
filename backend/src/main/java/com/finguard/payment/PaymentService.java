package com.finguard.payment;

import com.finguard.blockchain.ChainSettlementService;
import com.finguard.common.KycGateway;
import com.finguard.common.KycSnapshot;
import com.finguard.fx.FxQuote;
import com.finguard.fx.FxService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class PaymentService {

    private static final Pattern ETH_ADDRESS_PATTERN = Pattern.compile("^0x[0-9a-fA-F]{40}$");
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final PaymentRepository paymentRepository;
    private final PaymentStateMachine stateMachine;
    private final KycGateway kycGateway;
    private final FxService fxService;
    private final ChainSettlementService chainSettlementService;

    @Value("${PAYMENT_MIN_INR:100}")
    private BigDecimal minInr;

    @Value("${PAYMENT_MAX_INR:100000}")
    private BigDecimal maxInr;

    @Value("${PUBLIC_BASE_URL:http://localhost:5173}")
    private String publicBaseUrl;

    public PaymentService(
        PaymentRepository paymentRepository,
        PaymentStateMachine stateMachine,
        KycGateway kycGateway,
        FxService fxService,
        ChainSettlementService chainSettlementService
    ) {
        this.paymentRepository = paymentRepository;
        this.stateMachine = stateMachine;
        this.kycGateway = kycGateway;
        this.fxService = fxService;
        this.chainSettlementService = chainSettlementService;
    }

    public record CreatePaymentRequest(
        BigDecimal amountInr,
        String purpose,
        String walletAddress,
        String method,
        UUID quoteId
    ) {}

    public record QrPayload(String payload, Instant expiresAt) {}

    public record PaymentResponse(
        UUID id,
        String reference,
        String status,
        BigDecimal amountInr,
        String purpose,
        String walletAddress,
        QrPayload qr,
        Instant createdAt,
        Instant paidAt
    ) {}

    @Transactional
    public PaymentResponse initiate(UUID userId, String idempotencyKey, CreatePaymentRequest req) {
        KycSnapshot kyc = kycGateway.requireApproved(userId);

        if (req.amountInr() == null || req.amountInr().scale() > 2
            || req.amountInr().compareTo(minInr) < 0 || req.amountInr().compareTo(maxInr) > 0) {
            throw new IllegalArgumentException("Amount must be between ₹" + minInr + " and ₹" + maxInr);
        }

        if (req.walletAddress() == null || !ETH_ADDRESS_PATTERN.matcher(req.walletAddress()).matches()) {
            throw new IllegalArgumentException("Invalid Ethereum/Polygon wallet address");
        }

        Optional<Payment> existing = paymentRepository.findByUserIdAndIdempotencyKey(userId, idempotencyKey);
        if (existing.isPresent()) {
            return toResponse(existing.get());
        }

        FxQuote quote = fxService.requireValidQuote(req.quoteId());

        Payment payment = new Payment();
        payment.setReference(generateReference());
        payment.setUserId(userId);
        payment.setKycCaseId(kyc.caseId());
        payment.setKycApprovedAt(kyc.verifiedAt());
        payment.setAmountPaise(req.amountInr().movePointRight(2).longValueExact());
        payment.setPurpose(req.purpose());
        payment.setPaymentMethod(req.method() != null ? req.method() : "MOCK_QR");
        payment.setFxQuoteId(quote.getId());
        payment.setWalletAddress(req.walletAddress());
        payment.setIdempotencyKey(idempotencyKey);

        stateMachine.assertTransition(PaymentState.CREATED, PaymentState.AWAITING_PAYMENT);
        payment.setStatus(PaymentState.AWAITING_PAYMENT);
        payment.setMockToken(generateToken32());
        payment.setExpiresAt(Instant.now().plus(10, ChronoUnit.MINUTES));

        Payment saved = paymentRepository.save(payment);
        return toResponse(saved);
    }

    @Transactional
    public PaymentResponse approveMockPayment(String token) {
        Payment payment = findValidMockToken(token);
        int updated = paymentRepository.compareAndSetPaid(
            payment.getId(),
            PaymentState.AWAITING_PAYMENT,
            PaymentState.PAID,
            Instant.now()
        );
        if (updated == 0) {
            throw new IllegalStateException("Payment is no longer awaiting approval");
        }
        Payment paidPayment = paymentRepository.findById(payment.getId()).orElseThrow();
        UUID paidId = paidPayment.getId();

        // Wait until PostgreSQL commits PAID before starting the async blockchain transfer
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                chainSettlementService.settlePaidPaymentAsync(paidId);
            }
        });

        return toResponse(paidPayment);
    }

    @Transactional
    public PaymentResponse declineMockPayment(String token) {
        Payment payment = findValidMockToken(token);
        stateMachine.assertTransition(payment.getStatus(), PaymentState.FAILED);
        payment.setStatus(PaymentState.FAILED);
        return toResponse(paymentRepository.save(payment));
    }

    @Transactional
    public PaymentResponse cancelPayment(UUID paymentId, UUID userId) {
        Payment payment = paymentRepository.findById(paymentId)
            .filter(p -> p.getUserId().equals(userId))
            .orElseThrow(() -> new IllegalArgumentException("Payment not found"));
        stateMachine.assertTransition(payment.getStatus(), PaymentState.CANCELLED);
        payment.setStatus(PaymentState.CANCELLED);
        return toResponse(paymentRepository.save(payment));
    }

    public PaymentResponse getPayment(UUID paymentId, UUID userId) {
        Payment payment = paymentRepository.findById(paymentId)
            .filter(p -> p.getUserId().equals(userId))
            .orElseThrow(() -> new IllegalArgumentException("Payment not found"));
        return toResponse(payment);
    }

    public List<PaymentResponse> listUserPayments(UUID userId) {
        return paymentRepository.findByUserIdOrderByCreatedAtDesc(userId)
            .stream()
            .map(this::toResponse)
            .toList();
    }

    public Payment findValidMockToken(String token) {
        Payment payment = paymentRepository.findByMockToken(token)
            .orElseThrow(() -> new IllegalArgumentException("Invalid payment QR token"));
        if (payment.getStatus() != PaymentState.AWAITING_PAYMENT) {
            throw new IllegalStateException("QR token has already been used or cancelled");
        }
        if (payment.getExpiresAt() != null && Instant.now().isAfter(payment.getExpiresAt())) {
            payment.setStatus(PaymentState.EXPIRED);
            paymentRepository.save(payment);
            throw new IllegalStateException("QR token has expired");
        }
        return payment;
    }

    public PaymentResponse toResponse(Payment p) {
        String qrUrl = "/pay/mock/" + p.getMockToken();
        return new PaymentResponse(
            p.getId(),
            p.getReference(),
            p.getStatus().name(),
            BigDecimal.valueOf(p.getAmountPaise(), 2),
            p.getPurpose(),
            p.getWalletAddress(),
            new QrPayload(qrUrl, p.getExpiresAt()),
            p.getCreatedAt(),
            p.getPaidAt()
        );
    }

    private String generateReference() {
        byte[] bytes = new byte[3];
        SECURE_RANDOM.nextBytes(bytes);
        return "PAY-" + HexFormat.of().withUpperCase().formatHex(bytes);
    }

    private String generateToken32() {
        byte[] bytes = new byte[16];
        SECURE_RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}