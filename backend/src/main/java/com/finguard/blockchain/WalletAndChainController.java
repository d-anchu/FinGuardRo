package com.finguard.blockchain;

import com.finguard.common.KycGateway;
import com.finguard.common.KycSnapshot;
import com.finguard.fx.FxQuote;
import com.finguard.fx.FxQuoteRepository;
import com.finguard.payment.Payment;
import com.finguard.payment.PaymentRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class WalletAndChainController {

    private final TokenService tokenService;
    private final UsdcTransactionRepository usdcRepo;
    private final ChainSettlementService settlementService;
    private final PaymentRepository paymentRepository;
    private final FxQuoteRepository fxQuoteRepository;
    private final KycGateway kycGateway;

    @Value("${EXPLORER_TX_BASE:https://amoy.polygonscan.com/tx/}")
    private String explorerBaseUrl;

    public WalletAndChainController(
        TokenService tokenService,
        UsdcTransactionRepository usdcRepo,
        ChainSettlementService settlementService,
        PaymentRepository paymentRepository,
        FxQuoteRepository fxQuoteRepository,
        KycGateway kycGateway
    ) {
        this.tokenService = tokenService;
        this.usdcRepo = usdcRepo;
        this.settlementService = settlementService;
        this.paymentRepository = paymentRepository;
        this.fxQuoteRepository = fxQuoteRepository;
        this.kycGateway = kycGateway;
    }

    @GetMapping("/wallet/balance")
    public Map<String, Object> getOnChainBalance(@RequestParam String address) throws Exception {
        BigInteger baseUnits = tokenService.balanceOf(address);
        BigDecimal formatted = new BigDecimal(baseUnits, 6);
        return Map.of(
            "address", address,
            "balanceBaseUnits", baseUnits,
            "balanceUsdc", formatted,
            "symbol", "tUSDC",
            "badge", "TESTNET — tUSDC HAS NO VALUE"
        );
    }

    @GetMapping("/usdc/transactions/{paymentId}")
    public Map<String, Object> getUsdcTransaction(@PathVariable UUID paymentId) {
        UsdcTransaction tx = usdcRepo.findByPaymentId(paymentId)
            .orElseThrow(() -> new IllegalArgumentException("Conversion not found yet"));
        String explorerUrl = tx.getTxHash() != null ? explorerBaseUrl + tx.getTxHash() : null;
        return Map.of(
            "transaction", tx,
            "explorerUrl", explorerUrl != null ? explorerUrl : "",
            "badge", "TESTNET — tUSDC HAS NO VALUE"
        );
    }

    @PostMapping("/usdc/transactions/{paymentId}/retry")
    public Map<String, String> retryTransaction(@PathVariable UUID paymentId) throws Exception {
        settlementService.retryFailedTransfer(paymentId);
        return Map.of("status", "RETRY_SUBMITTED");
    }

    @GetMapping("/demo/summary/{paymentId}")
    public Map<String, Object> getJudgeSummary(@PathVariable UUID paymentId) throws Exception {
        Payment payment = paymentRepository.findById(paymentId).orElseThrow();
        KycSnapshot kyc = kycGateway.getSnapshot(payment.getUserId());
        FxQuote quote = fxQuoteRepository.findById(payment.getFxQuoteId()).orElseThrow();
        UsdcTransaction tx = usdcRepo.findByPaymentId(paymentId).orElse(null);

        BigInteger liveUnits = tokenService.balanceOf(payment.getWalletAddress());
        BigDecimal liveBalance = new BigDecimal(liveUnits, 6);

        return Map.of(
            "kyc", kyc,
            "payment", payment,
            "fxQuote", quote,
            "usdcTransaction", tx != null ? tx : Map.of("blockchainStatus", "PENDING"),
            "explorerUrl", (tx != null && tx.getTxHash() != null) ? explorerBaseUrl + tx.getTxHash() : "",
            "liveOnChainBalanceUsdc", liveBalance
        );
    }
}