package com.finguard.fx;

import org.springframework.web.bind.annotation.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/fx")
public class FxController {

    private final FxService fxService;
    private final ConversionService conversionService;

    public FxController(FxService fxService, ConversionService conversionService) {
        this.fxService = fxService;
        this.conversionService = conversionService;
    }

    public record QuoteResponse(
        UUID quoteId,
        BigDecimal inrPerUsd,
        String source,
        boolean isDemo,
        LocalDate rateDate,
        BigDecimal usdAmount,
        BigDecimal usdcAmount,
        Instant validUntil
    ) {}

    @GetMapping("/quote")
    public QuoteResponse getQuote(@RequestParam BigDecimal amountInr) {
        long paise = amountInr.movePointRight(2).longValueExact();
        FxQuote quote = fxService.createQuote();
        ConversionService.ConversionResult calc = conversionService.calculateFromPaise(paise, quote.getInrPerUsd());

        return new QuoteResponse(
            quote.getId(),
            quote.getInrPerUsd(),
            quote.getSource(),
            quote.isDemo(),
            quote.getRateDate(),
            calc.usdAmount(),
            calc.usdcAmount(),
            quote.getValidUntil()
        );
    }
}