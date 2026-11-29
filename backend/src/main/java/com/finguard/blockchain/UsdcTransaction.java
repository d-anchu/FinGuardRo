package com.finguard.blockchain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "usdc_transactions")
public class UsdcTransaction {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "payment_id", nullable = false, unique = true)
    private UUID paymentId;

    @Column(name = "usd_amount", nullable = false, precision = 18, scale = 6)
    private BigDecimal usdAmount;

    @Column(name = "usdc_amount", nullable = false, precision = 18, scale = 6)
    private BigDecimal usdcAmount;

    @Column(name = "usdc_base_units", nullable = false, precision = 38, scale = 0)
    private BigInteger usdcBaseUnits;

    @Column(name = "exchange_rate", nullable = false, precision = 18, scale = 6)
    private BigDecimal exchangeRate;

    @Column(name = "wallet_address", nullable = false, length = 42)
    private String walletAddress;

    @Column(name = "token_address", nullable = false, length = 42)
    private String tokenAddress;

    @Column(name = "token_mode", nullable = false, length = 20)
    private String tokenMode;

    @Column(nullable = false, length = 30)
    private String network;

    @Column(name = "chain_id", nullable = false)
    private int chainId;

    @Column(name = "tx_hash", length = 66)
    private String txHash;

    @Column(name = "blockchain_status", nullable = false, length = 20)
    private String blockchainStatus;

    @Column(name = "block_number")
    private Long blockNumber;

    @Column(nullable = false)
    private int attempts = 0;

    @Column(length = 300)
    private String error;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    public UUID getId() { return id; }
    public UUID getPaymentId() { return paymentId; }
    public void setPaymentId(UUID paymentId) { this.paymentId = paymentId; }
    public BigDecimal getUsdAmount() { return usdAmount; }
    public void setUsdAmount(BigDecimal usdAmount) { this.usdAmount = usdAmount; }
    public BigDecimal getUsdcAmount() { return usdcAmount; }
    public void setUsdcAmount(BigDecimal usdcAmount) { this.usdcAmount = usdcAmount; }
    public BigInteger getUsdcBaseUnits() { return usdcBaseUnits; }
    public void setUsdcBaseUnits(BigInteger usdcBaseUnits) { this.usdcBaseUnits = usdcBaseUnits; }
    public BigDecimal getExchangeRate() { return exchangeRate; }
    public void setExchangeRate(BigDecimal exchangeRate) { this.exchangeRate = exchangeRate; }
    public String getWalletAddress() { return walletAddress; }
    public void setWalletAddress(String walletAddress) { this.walletAddress = walletAddress; }
    public String getTokenAddress() { return tokenAddress; }
    public void setTokenAddress(String tokenAddress) { this.tokenAddress = tokenAddress; }
    public String getTokenMode() { return tokenMode; }
    public void setTokenMode(String tokenMode) { this.tokenMode = tokenMode; }
    public String getNetwork() { return network; }
    public void setNetwork(String network) { this.network = network; }
    public int getChainId() { return chainId; }
    public void setChainId(int chainId) { this.chainId = chainId; }
    public String getTxHash() { return txHash; }
    public void setTxHash(String txHash) { this.txHash = txHash; }
    public String getBlockchainStatus() { return blockchainStatus; }
    public void setBlockchainStatus(String blockchainStatus) { this.blockchainStatus = blockchainStatus; }
    public Long getBlockNumber() { return blockNumber; }
    public void setBlockNumber(Long blockNumber) { this.blockNumber = blockNumber; }
    public int getAttempts() { return attempts; }
    public void setAttempts(int attempts) { this.attempts = attempts; }
    public String getError() { return error; }
    public void setError(String error) { this.error = error; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getConfirmedAt() { return confirmedAt; }
    public void setConfirmedAt(Instant confirmedAt) { this.confirmedAt = confirmedAt; }
}