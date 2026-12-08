package com.finguard.compliance.core;

import java.util.List;
import java.util.Map;

public record KycBundleResult(
        String decision,
        int riskScore,
        boolean nameConsistent,
        double minNameSimilarity,
        boolean dobConsistent,
        String normalizedDob,
        boolean addressConsistent,
        double addressSimilarity,
        boolean pinCodeMatch,
        boolean aadhaarChecksumValid,
        boolean panFormatValid,
        boolean dlFormatValid,
        Map<String, Double> faceSimilarityByDoc,
        boolean allFacesMatched,
        Map<String, Map<String, String>> extractedByDoc,
        List<String> reasonCodes
) {}
