package com.finguard.compliance.core;

import java.time.LocalDate;
import java.time.Period;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Validates the identity details a customer types in. Returns field -> message; empty map = valid. */
public final class ApplicantValidator {

    public record ApplicantInput(String fullName, LocalDate dateOfBirth, String nationality, String residenceCountry,
                                 String addressLine, String city, String postalCode, String docType, String docNumber) {}

    private static final Pattern NAME = Pattern.compile("^\\p{L}[\\p{L} .'\\-]{1,99}$");
    private static final Pattern PIN_IN = Pattern.compile("^[1-9]\\d{5}$");
    private static final Pattern POSTAL = Pattern.compile("^[A-Za-z0-9 \\-]{3,12}$");
    private static final Set<String> COUNTRIES = Set.of(Locale.getISOCountries());
    public static final int MIN_AGE = 18;

    private ApplicantValidator() {}

    public static Map<String, String> validate(ApplicantInput in, LocalDate today) {
        Map<String, String> e = new LinkedHashMap<>();
        if (in == null) { e.put("application", "required"); return e; }

        if (blank(in.fullName()) || !NAME.matcher(in.fullName().trim()).matches())
            e.put("fullName", "Enter your full name as printed on your ID (letters only)");

        if (in.dateOfBirth() == null) e.put("dateOfBirth", "Required");
        else if (!in.dateOfBirth().isBefore(today)) e.put("dateOfBirth", "Must be in the past");
        else {
            int age = Period.between(in.dateOfBirth(), today).getYears();
            if (age < MIN_AGE) e.put("dateOfBirth", "You must be at least " + MIN_AGE);
            else if (age > 110) e.put("dateOfBirth", "Please check the date of birth");
        }

        country(e, "nationality", in.nationality());
        country(e, "residenceCountry", in.residenceCountry());

        if (blank(in.addressLine()) || in.addressLine().trim().length() < 8 || in.addressLine().length() > 500)
            e.put("addressLine", "Enter your full residential address");
        if (blank(in.city())) e.put("city", "Required");

        String cc = in.residenceCountry() == null ? "" : in.residenceCountry().toUpperCase(Locale.ROOT);
        if (blank(in.postalCode()) || !(cc.equals("IN") ? PIN_IN : POSTAL).matcher(in.postalCode().trim()).matches())
            e.put("postalCode", cc.equals("IN") ? "Enter a valid 6-digit PIN code" : "Enter a valid postal code");

        DocType type = parseDocType(in.docType());
        if (type == null) e.put("docType", "Must be one of PASSPORT, AADHAAR, PAN, DRIVING_LICENCE, VOTER_ID");
        else if (blank(in.docNumber()) || !DocumentNumbers.isValid(type, in.docNumber()))
            e.put("docNumber", "Not a valid " + type + " number");
        return e;
    }

    public static DocType parseDocType(String s) {
        if (s == null) return null;
        try { return DocType.valueOf(s.trim().toUpperCase(Locale.ROOT)); } catch (IllegalArgumentException ex) { return null; }
    }

    private static void country(Map<String, String> e, String field, String v) {
        if (blank(v) || !COUNTRIES.contains(v.trim().toUpperCase(Locale.ROOT))) e.put(field, "Use a 2-letter ISO country code, e.g. IN");
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }
}
