package com.finguard.compliance.core;

import java.util.regex.Pattern;

/** Format rules for Indian identity document numbers, plus masking. */
public final class DocumentNumbers {
    private static final Pattern AADHAAR = Pattern.compile("^[2-9]\\d{11}$");
    private static final Pattern PAN = Pattern.compile("^[A-Z]{5}\\d{4}[A-Z]$");
    private static final Pattern PASSPORT = Pattern.compile("^[A-Z]\\d{7}$");
    private static final Pattern DL = Pattern.compile("^[A-Z]{2}\\d{2}(19|20)\\d{2}\\d{7}$");
    private static final Pattern VOTER = Pattern.compile("^[A-Z]{3}\\d{7}$");

    private DocumentNumbers() {}

    /** Upper-case and strip spaces / hyphens so "1234 5678 9012" == "123456789012". */
    public static String normalize(String s) {
        return s == null ? "" : s.toUpperCase().replaceAll("[\\s\\-]", "");
    }

    public static boolean isValid(DocType type, String number) {
        String n = normalize(number);
        return switch (type) {
            case AADHAAR -> AADHAAR.matcher(n).matches() && Verhoeff.isValid(n);
            case PAN -> PAN.matcher(n).matches();
            case PASSPORT -> PASSPORT.matcher(n).matches();
            case DRIVING_LICENCE -> DL.matcher(n).matches();
            case VOTER_ID -> VOTER.matcher(n).matches();
        };
    }

    /** Only the last four characters are ever stored or shown. */
    public static String mask(DocType type, String number) {
        String n = normalize(number);
        if (n.length() <= 4) return "XXXX";
        String last4 = n.substring(n.length() - 4);
        if (type == DocType.AADHAAR) return "XXXX XXXX " + last4;
        return "X".repeat(n.length() - 4) + last4;
    }
}
