package com.finguard.fx;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

@Service
public class FxService {

    private final FxQuoteRepository quoteRepository;
    private final RestTemplate restTemplate;

    @Value("${FX_BASE_URL:https://api.frankfurter.dev/v1}")
    private String fxBaseUrl;

    @Value("${FX_MODE:LIVE_ECB}")
    private String fxMode;

    @Value("${FX_FIXED_INR_PER_USD:90.00}")
    private BigDecimal fixedRate;

    @Value("${FX_QUOTE_TTL_SECONDS:300}")
    private long quoteTtlSeconds;

    public FxService(FxQuoteRepository quoteRepository) {
        this.quoteRepository = quoteRepository;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000); // 3-second timeout so demo never hangs
        factory.setReadTimeout(3000);
        this.restTemplate = new RestTemplate(factory);
    }

    public FxQuote createQuote() {
        FxQuote quote = new FxQuote();
        quote.setValidUntil(Instant.now().plusSeconds(quoteTtlSeconds));

        if ("LIVE_ECB".equalsIgnoreCase(fxMode)) {
            try {
                String url = fxBaseUrl + "/latest?base=USD&symbols=INR";
                @SuppressWarnings("unchecked")
                Map<String, Object> response = restTemplate.getForObject(url, Map.class);

                if (response != null && response.containsKey("rates")) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> rates = (Map<String, Object>) response.get("rates");
                    BigDecimal liveInr = new BigDecimal(rates.get("INR").toString());
                    String dateStr = response.get("date").toString();

                    quote.setInrPerUsd(liveInr);
                    quote.setSource("ECB_FRANKFURTER");
                    quote.setRateDate(LocalDate.parse(dateStr));
                    quote.setDemo(false);
                    return quoteRepository.save(quote);
                }
            } catch (Exception ignored) {
                // Fall back cleanly to fixed demo rate if Frankfurter API is unreachable
            }
        }

        quote.setInrPerUsd(fixedRate);
        quote.setSource("DEMO_FIXED");
        quote.setRateDate(LocalDate.now());
        quote.setDemo(true);
        return quoteRepository.save(quote);
    }

    public FxQuote requireValidQuote(UUID quoteId) {
        FxQuote quote = quoteRepository.findById(quoteId)
            .orElseThrow(() -> new IllegalArgumentException("FX quote not found"));
        if (Instant.now().isAfter(quote.getValidUntil())) {
            throw new IllegalStateException("QUOTE_EXPIRED");
        }
        return quote;
    }
}