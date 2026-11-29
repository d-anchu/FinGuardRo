package com.finguard.fx;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "fx_quotes")
public class FxQuote {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "inr_per_usd", nullable = false, precision = 18, scale = 6)
    private BigDecimal inrPerUsd;

    @Column(nullable = false, length = 30)
    private String source; // ECB_FRANKFURTER or DEMO_FIXED

    @Column(name = "rate_date")
    private LocalDate rateDate;

    @Column(name = "fetched_at", nullable = false)
    private Instant fetchedAt = Instant.now();

    @Column(name = "valid_until", nullable = false)
    private Instant validUntil;

    @Column(name = "is_demo", nullable = false)
    private boolean isDemo;

    // Getters and Setters
    public UUID getId() { return id; }
    public BigDecimal getInrPerUsd() { return inrPerUsd; }
    public void setInrPerUsd(BigDecimal inrPerUsd) { this.inrPerUsd = inrPerUsd; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public LocalDate getRateDate() { return rateDate; }
    public void setRateDate(LocalDate rateDate) { this.rateDate = rateDate; }
    public Instant getFetchedAt() { return fetchedAt; }
    public Instant getValidUntil() { return validUntil; }
    public void setValidUntil(Instant validUntil) { this.validUntil = validUntil; }
    public boolean isDemo() { return isDemo; }
    public void setDemo(boolean demo) { isDemo = demo; }
}