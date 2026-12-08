package com.finguard.compliance.core;

import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class CrossDocumentVerifier {

    private static final Pattern PAN_PATTERN = Pattern.compile("^[A-Z]{5}[0-9]{4}[A-Z]$");
    private static final Pattern PIN_PATTERN = Pattern.compile("\\b[1-9][0-9]{5}\\b");
    private static final double NAME_THRESHOLD = 0.85;
    private static final double ADDRESS_THRESHOLD = 0.70;
    private static final double FACE_THRESHOLD = 0.45;

    public KycBundleResult verify(
            Map<String, Map<String, String>> extractedByDoc,
            Map<String, Double> faceSimilarityByDoc
    ) {
        List<String> reasons = new ArrayList<>();
        int risk = 0;

        // A document counts as "provided" if it was uploaded (key present, even if OCR found no fields)
        boolean hasAadhaar = extractedByDoc.containsKey("Aadhaar");
        boolean hasPan = extractedByDoc.containsKey("Pan_Card");
        boolean hasDl = extractedByDoc.containsKey("Driving_License");
        int docCount = (hasAadhaar ? 1 : 0) + (hasPan ? 1 : 0) + (hasDl ? 1 : 0);

        Map<String, String> aadhaar = extractedByDoc.getOrDefault("Aadhaar", Map.of());
        Map<String, String> pan = extractedByDoc.getOrDefault("Pan_Card", Map.of());
        Map<String, String> dl = extractedByDoc.getOrDefault("Driving_License", Map.of());

        // 1. ID format checks, only for provided documents
        boolean aadhaarValid = true;
        if (hasAadhaar) {
            String rawAadhaar = firstNonBlank(aadhaar, "Aadhaar", "Aadhaar_Number").replaceAll("\\s+", "");
            aadhaarValid = rawAadhaar.matches("\\d{12}") && Verhoeff.isValid(rawAadhaar);
            if (!aadhaarValid) { reasons.add("AADHAAR_CHECKSUM_OR_FORMAT_FAILED"); risk += 35; }
        }

        boolean panValid = true;
        if (hasPan) {
            String rawPan = firstNonBlank(pan, "PAN").replaceAll("\\s+", "").toUpperCase();
            panValid = PAN_PATTERN.matcher(rawPan).matches();
            if (!panValid) { reasons.add("PAN_FORMAT_INVALID"); risk += 30; }
        }

        boolean dlValid = true;
        if (hasDl) {
            String rawDl = firstNonBlank(dl, "DL No").replaceAll("\\s+", "").toUpperCase();
            dlValid = rawDl.length() >= 10;
            if (!dlValid) { reasons.add("DL_NUMBER_MISSING_OR_INVALID"); risk += 20; }
        }

        // 2. Name consistency across the provided documents (needs 2+ documents)
        List<String> names = new ArrayList<>();
        if (hasAadhaar) names.add(firstNonBlank(aadhaar, "Name", "Aadhaar_Name"));
        if (hasPan) names.add(firstNonBlank(pan, "Name"));
        if (hasDl) names.add(firstNonBlank(dl, "Name"));

        boolean nameConsistent = true;
        double minNameSim = 1.0;
        if (docCount >= 2) {
            for (int i = 0; i < names.size(); i++) {
                for (int j = i + 1; j < names.size(); j++) {
                    minNameSim = Math.min(minNameSim, NameMatcher.similarity(names.get(i), names.get(j), true));
                }
            }
            nameConsistent = names.stream().noneMatch(String::isBlank) && minNameSim >= NAME_THRESHOLD;
            if (!nameConsistent) { reasons.add("CROSS_DOC_NAME_MISMATCH"); risk += 30; }
        } else {
            reasons.add("NAME_CHECK_SKIPPED_SINGLE_DOC");
        }

        // 3. DOB consistency across the provided documents (needs 2+ documents)
        List<String> dobs = new ArrayList<>();
        if (hasAadhaar) dobs.add(normalizeDob(firstNonBlank(aadhaar, "DOB", "Aadhaar_DOB")));
        if (hasPan) dobs.add(normalizeDob(firstNonBlank(pan, "DOB")));
        if (hasDl) dobs.add(normalizeDob(firstNonBlank(dl, "DOB")));

        boolean dobConsistent = true;
        String dobA = dobs.isEmpty() ? null : dobs.get(0);
        if (docCount >= 2) {
            dobConsistent = dobA != null && dobs.stream().allMatch(d -> d != null && d.equals(dobs.get(0)));
            if (!dobConsistent) { reasons.add("CROSS_DOC_DOB_MISMATCH"); risk += 35; }
        } else {
            reasons.add("DOB_CHECK_SKIPPED_SINGLE_DOC");
        }

        // 4. Address & PIN (Aadhaar vs DL) only when both provided AND both yielded an address
        String addrAadhaar = firstNonBlank(aadhaar, "Address", "Aadhaar_Address");
        String addrDl = firstNonBlank(dl, "Address");
        boolean addressComparable = !addrAadhaar.isBlank() && !addrDl.isBlank();

        double addrSim = 0.0;
        boolean pinMatch = false;
        boolean addressConsistent = true;

        if (addressComparable) {
            addrSim = NameMatcher.similarity(addrAadhaar, addrDl, true);
            String pinA = extractPin(addrAadhaar);
            String pinD = extractPin(addrDl);
            pinMatch = pinA != null && pinA.equals(pinD);
            addressConsistent = pinMatch || addrSim >= ADDRESS_THRESHOLD;
            if (!addressConsistent) { reasons.add("ADDRESS_PIN_MISMATCH_REVIEW"); risk += 15; }
        } else {
            reasons.add("ADDRESS_NOT_COMPARED");
        }

        // 5. Face match: every PROVIDED document must contain a portrait matching the selfie
        List<String> providedFamilies = new ArrayList<>();
        if (hasAadhaar) providedFamilies.add("Aadhaar");
        if (hasPan) providedFamilies.add("Pan_Card");
        if (hasDl) providedFamilies.add("Driving_License");

        boolean allFacesMatched = !providedFamilies.isEmpty() && providedFamilies.stream().allMatch(f -> {
            Double score = faceSimilarityByDoc.get(f);
            return score != null && score >= FACE_THRESHOLD;
        });
        if (!allFacesMatched) {
            reasons.add("BIOMETRIC_FACE_MISMATCH_OR_MISSING_PORTRAIT");
            risk += 50;
        }

        // 6. Decision routing
        String decision;
        if (!aadhaarValid || !panValid || !dlValid || !dobConsistent || !allFacesMatched) {
            decision = risk >= 65 ? "REJECTED" : "MANUAL_REVIEW";
        } else if (!nameConsistent || !addressConsistent) {
            decision = "MANUAL_REVIEW";
        } else {
            decision = "AUTO_APPROVED";
            reasons.add("PROVIDED_DOCS_AND_BIOMETRICS_VERIFIED_" + docCount);
        }

        return new KycBundleResult(
                decision,
                Math.min(risk, 100),
                nameConsistent,
                round(minNameSim),
                dobConsistent,
                dobA,
                addressConsistent,
                round(addrSim),
                pinMatch,
                aadhaarValid,
                panValid,
                dlValid,
                faceSimilarityByDoc,
                allFacesMatched,
                extractedByDoc,
                reasons
        );
    }

    private String firstNonBlank(Map<String, String> map, String... keys) {
        for (String key : keys) {
            String val = map.get(key);
            if (val != null && !val.isBlank()) return val.trim();
        }
        return "";
    }

    private String normalizeDob(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String cleaned = raw.replaceAll("[^0-9/\\-]", "").replace('-', '/');
        for (String fmt : List.of("dd/MM/yyyy", "d/M/yyyy", "yyyy/MM/dd")) {
            try {
                LocalDate parsed = LocalDate.parse(cleaned, DateTimeFormatter.ofPattern(fmt));
                return parsed.format(DateTimeFormatter.ISO_LOCAL_DATE);
            } catch (Exception ignored) {}
        }
        return null;
    }

    private String extractPin(String address) {
        Matcher m = PIN_PATTERN.matcher(address);
        return m.find() ? m.group() : null;
    }

    private double round(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}
