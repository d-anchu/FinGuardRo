package com.finguard.blockchain;

import com.finguard.payment.Payment;
import com.finguard.payment.PaymentRepository;
import com.finguard.payment.PaymentState;
import com.finguard.payment.PaymentStateMachine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    private static final Logger log = LoggerFactory.getLogger(ReceiptPoller.class);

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
    public void pollPendingReceipts() {
        recoverStuckPaidPayments();
        confirmSubmittedTransactions();
    }

    /**
     * Re-queues any PAID payment whose async settlement thread never started (e.g. the JVM
     * restarted between commit and afterCommit, or the @Async thread pool was exhausted).
     * Must NOT be @Transactional here — settlePaidPaymentAsync is @Async and spawns its own
     * transaction. Calling it from within an open transaction would cause the async thread to
     * read uncommitted state from the outer transaction on some JDBC drivers.
     */
    private void recoverStuckPaidPayments() {
        // findByStatus runs its own implicit read-only transaction; result list is detached.
        List<Payment> stuckPayments = paymentRepository.findByStatus(PaymentState.PAID);
        for (Payment p : stuckPayments) {
            if (p.getPaidAt() != null
                    && Duration.between(p.getPaidAt(), Instant.now()).getSeconds() >= 5) {
                log.warn("[ReceiptPoller] Recovering stuck PAID payment {} (paidAt={})",
                    p.getId(), p.getPaidAt());
                chainSettlementService.settlePaidPaymentAsync(p.getId());
            }
        }
    }

    /**
     * Polls Polygon Amoy for receipts of SUBMITTED transactions.
     * Each iteration is its own transaction so a single RPC error cannot roll back
     * confirmations of other transactions processed in the same tick.
     */
    private void confirmSubmittedTransactions() {
        List<UsdcTransaction> submitted = usdcRepo.findByBlockchainStatus("SUBMITTED");
        for (UsdcTransaction tx : submitted) {
            try {
                processSingleReceipt(tx.getId());
            } catch (Exception e) {
                log.error("[ReceiptPoller] Receipt check failed for txHash={} paymentId={}: {}",
                    tx.getTxHash(), tx.getPaymentId(), e.getMessage(), e);
            }
        }
    }

    @Transactional
    public void processSingleReceipt(java.util.UUID usdcTxId) throws Exception {
        UsdcTransaction tx = usdcRepo.findById(usdcTxId).orElseThrow();

        // Guard: another thread may have already confirmed this in the same tick
        if (!"SUBMITTED".equals(tx.getBlockchainStatus())) return;

        EthGetTransactionReceipt receiptResp = tokenService.getWeb3j()
            .ethGetTransactionReceipt(tx.getTxHash())
            .send();

        if (receiptResp.hasError()) {
            log.warn("[ReceiptPoller] RPC error querying receipt for {}: {}",
                tx.getTxHash(), receiptResp.getError().getMessage());
            return; // transient — will retry next tick
        }

        Optional<TransactionReceipt> receiptOpt = receiptResp.getTransactionReceipt();

        if (receiptOpt.isPresent()) {
            TransactionReceipt receipt = receiptOpt.get();
            if ("0x1".equals(receipt.getStatus())) {
                log.info("[ReceiptPoller] Transaction CONFIRMED: {} block={}",
                    tx.getTxHash(), receipt.getBlockNumber());
                tx.setBlockchainStatus("CONFIRMED");
                tx.setBlockNumber(receipt.getBlockNumber().longValue());
                tx.setConfirmedAt(Instant.now());
                usdcRepo.save(tx);

                Payment payment = paymentRepository.findById(tx.getPaymentId()).orElseThrow();
                stateMachine.assertTransition(payment.getStatus(), PaymentState.COMPLETED);
                payment.setStatus(PaymentState.COMPLETED);
                paymentRepository.save(payment);
            } else {
                log.error("[ReceiptPoller] Transaction REVERTED on-chain: {} status={}",
                    tx.getTxHash(), receipt.getStatus());
                markTimedOutOrReverted(tx, "Transaction reverted on-chain (status=" + receipt.getStatus() + ")");
            }
        } else if (Duration.between(tx.getCreatedAt(), Instant.now()).toMinutes() >= 3) {
            log.error("[ReceiptPoller] Transaction TIMEOUT — not mined within 3 minutes: {}",
                tx.getTxHash());
            markTimedOutOrReverted(tx, "TIMEOUT: Not mined within 3 minutes");
        }
        // else: still pending — will check next tick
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
