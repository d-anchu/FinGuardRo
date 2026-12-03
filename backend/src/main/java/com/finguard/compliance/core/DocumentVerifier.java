package com.finguard.compliance.core;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Compares what OCR read from a document with what the customer declared and with basic document rules.
 * Hard failures (expired document) reject the document; anything doubtful goes to a human reviewer.
 */
public final class DocumentVerifier {

    public enum Status { PASS, WARN, FAIL }
    public enum Outcome { VERIFIED, NEEDS_REVIEW, REJECTED }

    public record Check(String code, Status status, String detail) {}
    public record Declared(String fullName, LocalDate dateOfBirth, DocType docType, String normalizedNumber) {}
    public record Verification(List<Check> checks, Outcome outcome, String reason) {}

    public static final double NAME_PASS = 0.88;
    public static final double NAME_REVIEW = 0.70;

    private DocumentVerifier() {}

    public static Verification verify(IdentityFieldExtractor.Extracted x, double meanConfidence, DocType uploadedType,
                                      Declared declared, LocalDate today, double minConfidence) {
        List<Check> c = new ArrayList<>();

        c.add(meanConfidence >= minConfidence
            ? new Check("OCR_CONFIDENCE", Status.PASS, "Mean OCR confidence " + fmt(meanConfidence))
            : new Check("OCR_CONFIDENCE", Status.WARN, "Low OCR confidence " + fmt(meanConfidence) + " (minimum " + fmt(minConfidence) + ")"));

        if (x.fullName() == null) c.add(new Check("NAME_PRESENT", Status.WARN, "Name could not be read"));
        else {
            double sim = NameMatcher.similarity(declared.fullName(), x.fullName(), true);
            c.add(sim >= NAME_PASS ? new Check("NAME_MATCH", Status.PASS, "Name matches declared name (" + fmt(sim * 100) + "%)")
                : new Check("NAME_MATCH", Status.WARN, "Name differs from declared name (" + fmt(sim * 100) + "% similar)"));
        }

        if (x.dateOfBirth() == null) c.add(new Check("DOB_PRESENT", Status.WARN, "Date of birth could not be read"));
        else c.add(x.dateOfBirth().equals(declared.dateOfBirth())
            ? new Check("DOB_MATCH", Status.PASS, "Date of birth matches")
            : new Check("DOB_MATCH", Status.WARN, "Date of birth differs from declared value"));

        if (x.documentNumber() == null) c.add(new Check("NUMBER_PRESENT", Status.WARN, "Document number could not be read"));
        else {
            c.add(DocumentNumbers.isValid(uploadedType, x.documentNumber())
                ? new Check("NUMBER_FORMAT", Status.PASS, "Document number format valid")
                : new Check("NUMBER_FORMAT", Status.WARN, "Document number fails format/checksum - likely misread"));
            if (uploadedType == declared.docType()) {
                c.add(DocumentNumbers.normalize(x.documentNumber()).equals(declared.normalizedNumber())
                    ? new Check("NUMBER_MATCH", Status.PASS, "Document number matches declared number")
                    : new Check("NUMBER_MATCH", Status.WARN, "Document number differs from declared number"));
            }
        }

        if (uploadedType.hasExpiry()) {
            if (x.expiryDate() == null) c.add(new Check("EXPIRY_PRESENT", Status.WARN, "Expiry date could not be read"));
            else if (x.expiryDate().isBefore(today)) c.add(new Check("EXPIRY", Status.FAIL, "Document expired on " + x.expiryDate()));
            else if (x.expiryDate().isBefore(today.plusDays(30))) c.add(new Check("EXPIRY", Status.WARN, "Document expires within 30 days"));
            else c.add(new Check("EXPIRY", Status.PASS, "Document is in date"));
        }

        Check fail = c.stream().filter(k -> k.status() == Status.FAIL).findFirst().orElse(null);
        if (fail != null) return new Verification(c, Outcome.REJECTED, fail.detail());
        boolean warn = c.stream().anyMatch(k -> k.status() == Status.WARN);
        return warn ? new Verification(c, Outcome.NEEDS_REVIEW, "Automatic checks need a reviewer")
                    : new Verification(c, Outcome.VERIFIED, "All automatic checks passed");
    }

    private static String fmt(double v) { return String.format(java.util.Locale.ROOT, "%.0f", v); }
}
