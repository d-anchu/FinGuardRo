package com.finguard.blockchain;

import com.finguard.payment.Payment;
import com.finguard.payment.PaymentRepository;
import com.finguard.payment.PaymentState;
import com.finguard.payment.PaymentStateMachine;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.web3j.protocol.core.methods.response.EthGetTransactionReceipt;
import org.web3j.protocol.core.methods.response.TransactionReceipt;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Component
public class ReceiptPoller {

    private final UsdcTransactionRepository usdcRepo;
    private final PaymentRepository paymentRepository;
    private final PaymentStateMachine stateMachine;
    private final TokenService tokenService;
    private final ChainSettlementService chainSettlementService;

    public ReceiptPoller(
        UsdcTransactionRepository usdcRepo,
        PaymentRepository paymentRepository,
        PaymentStateMachine stateMachine,
        TokenService tokenService,
        ChainSettlementService chainSettlementService
    ) {
        this.usdcRepo = usdcRepo;
        this.paymentRepository = paymentRepository;
        this.stateMachine = stateMachine;
        this.tokenService = tokenService;
        this.chainSettlementService = chainSettlementService;
    }

    @Scheduled(fixedDelay = 3000)
    @Transactional
    public void pollPendingReceipts() {
        // 1. Recover any PAID payment whose async settlement did not start yet
        for (Payment p : paymentRepository.findAll()) {
            if (p.getStatus() == PaymentState.PAID
                && p.getPaidAt() != null
                && Duration.between(p.getPaidAt(), Instant.now()).getSeconds() >= 3) {
                chainSettlementService.settlePaidPaymentAsync(p.getId());
            }
        }

        // 2. Poll Polygon Amoy receipts for submitted transactions
        List<UsdcTransaction> submitted = usdcRepo.findByBlockchainStatus("SUBMITTED");
        for (UsdcTransaction tx : submitted) {
            try {
                EthGetTransactionReceipt receiptResp = tokenService.getWeb3j()
                    .ethGetTransactionReceipt(tx.getTxHash())
                    .send();
                Optional<TransactionReceipt> receiptOpt = receiptResp.getTransactionReceipt();

                if (receiptOpt.isPresent()) {
                    TransactionReceipt receipt = receiptOpt.get();
                    if ("0x1".equals(receipt.getStatus())) {
                        tx.setBlockchainStatus("CONFIRMED");
                        tx.setBlockNumber(receipt.getBlockNumber().longValue());
                        tx.setConfirmedAt(Instant.now());
                        usdcRepo.save(tx);

                        Payment payment = paymentRepository.findById(tx.getPaymentId()).orElseThrow();
                        stateMachine.assertTransition(payment.getStatus(), PaymentState.COMPLETED);
                        payment.setStatus(PaymentState.COMPLETED);
                        paymentRepository.save(payment);
                    } else {
                        markTimedOutOrReverted(tx, "Transaction reverted on-chain");
                    }
                } else if (Duration.between(tx.getCreatedAt(), Instant.now()).toMinutes() >= 3) {
                    markTimedOutOrReverted(tx, "TIMEOUT: Not mined within 3 minutes");
                }
            } catch (Exception ignored) {
            }
        }
    }

    private void markTimedOutOrReverted(UsdcTransaction tx, String reason) {
        tx.setBlockchainStatus("FAILED");
        tx.setError(reason);
        usdcRepo.save(tx);

        paymentRepository.findById(tx.getPaymentId()).ifPresent(p -> {
            if (p.getStatus() == PaymentState.CHAIN_SUBMITTED) {
                p.setStatus(PaymentState.CHAIN_FAILED);
                paymentRepository.save(p);
            }
        });
    }
}