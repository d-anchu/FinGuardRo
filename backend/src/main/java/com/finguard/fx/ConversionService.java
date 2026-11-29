package com.finguard.fx;

import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;

@Service
public class ConversionService {

    public record ConversionResult(
        BigDecimal inrAmount,
        BigDecimal usdAmount,
        BigDecimal usdcAmount,
        BigInteger usdcBaseUnits
    ) {}

    public ConversionResult calculateFromPaise(long amountPaise, BigDecimal inrPerUsd) {
        if (amountPaise <= 0) {
            throw new IllegalArgumentException("Amount must be greater than zero");
        }
        if (inrPerUsd == null || inrPerUsd.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Exchange rate must be positive");
        }

        // 1. Convert paise (e.g., 1000000) to INR (10000.00)
        BigDecimal inr = BigDecimal.valueOf(amountPaise, 2);

        // 2. Divide INR by rate, keeping 6 decimal places and rounding DOWN
        BigDecimal usd = inr.divide(inrPerUsd, 6, RoundingMode.DOWN);

        // 3. 1 USD = 1 USDC (prototype parity assumption)
        BigDecimal usdc = usd;

        // 4. Shift decimal 6 places right to get exact ERC-20 base units (e.g., 111111111)
        BigInteger baseUnits = usdc.movePointRight(6).toBigIntegerExact();

        return new ConversionResult(inr, usd, usdc, baseUnits);
    }
}