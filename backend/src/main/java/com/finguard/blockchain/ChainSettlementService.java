package com.finguard.blockchain;

import com.finguard.common.KycGateway;
import com.finguard.fx.ConversionService;
import com.finguard.fx.FxQuote;
import com.finguard.fx.FxQuoteRepository;
import com.finguard.payment.Payment;
import com.finguard.payment.PaymentRepository;
import com.finguard.payment.PaymentState;
import com.finguard.payment.PaymentStateMachine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigInteger;
import java.util.Set;
import java.util.UUID;

@Service
public class ChainSettlementService {

    private static final Logger log = LoggerFactory.getLogger(ChainSettlementService.class);

    private final PaymentRepository paymentRepository;
    private final PaymentStateMachine stateMachine;
    private final FxQuoteRepository fxQuoteRepository;
    private final ConversionService conversionService;
    private final UsdcTransactionRepository usdcRepo;
    private final TokenService tokenService;
    private final KycGateway kycGateway;

    @Value("${TOKEN_ADDRESS}")
    private String tokenAddress;

    @Value("${TOKEN_MODE:MOCK_TUSDC}")
    private String tokenMode;

    @Value("${CHAIN_NAME:Polygon Amoy}")
    private String chainName;

    @Value("${CHAIN_ID:80002}")
    private int chainId;

    public ChainSettlementService(
        PaymentRepository paymentRepository,
        PaymentStateMachine stateMachine,
        FxQuoteRepository fxQuoteRepository,
        ConversionService conversionService,
        UsdcTransactionRepository usdcRepo,
        TokenService tokenService,
        KycGateway kycGateway
    ) {
        this.paymentRepository = paymentRepository;
        this.stateMachine = stateMachine;
        this.fxQuoteRepository = fxQuoteRepository;
        this.conversionService = conversionService;
        this.usdcRepo = usdcRepo;
        this.tokenService = tokenService;
        this.kycGateway = kycGateway;
    }

    @Async
    public void settlePaidPaymentAsync(UUID paymentId) {
        try {
            UsdcTransaction txRecord = allocateUsdc(paymentId);
            dispatchToBlockchain(paymentId, txRecord.getId());
        } catch (Exception e) {
            log.error("[ChainSettlement] Settlement failed for payment {} — {}", paymentId, e.getMessage(), e);
            markFailed(paymentId, e.getMessage());
        }
    }

    @Transactional
    public UsdcTransaction allocateUsdc(UUID paymentId) {
        Payment payment = paymentRepository.findById(paymentId).orElseThrow();
        kycGateway.requireApproved(payment.getUserId());

        if (usdcRepo.findByPaymentId(paymentId).isPresent()) {
            return usdcRepo.findByPaymentId(paymentId).get();
        }

        stateMachine.assertTransition(payment.getStatus(), PaymentState.CONVERTING);
        payment.setStatus(PaymentState.CONVERTING);
        paymentRepository.save(payment);

        FxQuote quote = fxQuoteRepository.findById(payment.getFxQuoteId()).orElseThrow();
        ConversionService.ConversionResult calc = conversionService.calculateFromPaise(
            payment.getAmountPaise(),
            quote.getInrPerUsd()
        );

        UsdcTransaction tx = new UsdcTransaction();
        tx.setPaymentId(payment.getId());
        tx.setUsdAmount(calc.usdAmount());
        tx.setUsdcAmount(calc.usdcAmount());
        tx.setUsdcBaseUnits(calc.usdcBaseUnits());
        tx.setExchangeRate(quote.getInrPerUsd());
        tx.setWalletAddress(payment.getWalletAddress());
        tx.setTokenAddress(tokenAddress);
        tx.setTokenMode(tokenMode);
        tx.setNetwork(chainName);
        tx.setChainId(chainId);
        tx.setBlockchainStatus("PENDING");
        UsdcTransaction savedTx = usdcRepo.save(tx);

        stateMachine.assertTransition(PaymentState.CONVERTING, PaymentState.USDC_ALLOCATED);
        payment.setStatus(PaymentState.USDC_ALLOCATED);
        paymentRepository.save(payment);

        return savedTx;
    }

    @Transactional
    public void dispatchToBlockchain(UUID paymentId, UUID usdcTxId) throws Exception {
        Payment payment = paymentRepository.findById(paymentId).orElseThrow();
        UsdcTransaction tx = usdcRepo.findById(usdcTxId).orElseThrow();

        if ("SUBMITTED".equals(tx.getBlockchainStatus()) || "CONFIRMED".equals(tx.getBlockchainStatus())) {
            return;
        }

        kycGateway.requireApproved(payment.getUserId());

        BigInteger treasuryBalance = tokenService.balanceOf(tokenService.getTreasuryAddress());
        if (treasuryBalance.compareTo(tx.getUsdcBaseUnits()) < 0) {
            throw new IllegalStateException("TREASURY_LOW: Treasury lacks sufficient tUSDC");
        }

        tx.setAttempts(tx.getAttempts() + 1);
        String txHash = tokenService.transfer(tx.getWalletAddress(), tx.getUsdcBaseUnits());

        tx.setTxHash(txHash);
        tx.setBlockchainStatus("SUBMITTED");
        tx.setError(null);
        usdcRepo.save(tx);

        stateMachine.assertTransition(payment.getStatus(), PaymentState.CHAIN_SUBMITTED);
        payment.setStatus(PaymentState.CHAIN_SUBMITTED);
        paymentRepository.save(payment);
    }

    @Transactional
    public void retryFailedTransfer(UUID paymentId) throws Exception {
        UsdcTransaction tx = usdcRepo.findByPaymentId(paymentId)
            .orElseThrow(() -> new IllegalArgumentException("USDC transaction not found"));
        if (!"FAILED".equals(tx.getBlockchainStatus())) {
            throw new IllegalStateException("Only FAILED transactions can be retried");
        }
        if (tx.getAttempts() >= 3) {
            throw new IllegalStateException("Maximum retry attempts (3) reached");
        }
        dispatchToBlockchain(paymentId, tx.getId());
    }

    // All states from which a failure can originate — including PAID (failed before allocateUsdc
    // completed) and CONVERTING (failed mid-allocation), not just the later blockchain states.
    private static final Set<PaymentState> FAILABLE_STATES = Set.of(
        PaymentState.PAID,
        PaymentState.CONVERTING,
        PaymentState.USDC_ALLOCATED,
        PaymentState.CHAIN_SUBMITTED
    );

    @Transactional
    public void markFailed(UUID paymentId, String reason) {
        paymentRepository.findById(paymentId).ifPresent(p -> {
            if (FAILABLE_STATES.contains(p.getStatus())) {
                log.warn("[ChainSettlement] Marking payment {} as CHAIN_FAILED (was {}): {}",
                    paymentId, p.getStatus(), reason);
                p.setStatus(PaymentState.CHAIN_FAILED);
                paymentRepository.save(p);
            }
        });
        usdcRepo.findByPaymentId(paymentId).ifPresent(tx -> {
            tx.setBlockchainStatus("FAILED");
            tx.setError(reason != null && reason.length() > 290 ? reason.substring(0, 290) : reason);
            usdcRepo.save(tx);
        });
    }
}