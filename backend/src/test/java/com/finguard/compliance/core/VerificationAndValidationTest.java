package com.finguard.compliance.core;

import static org.junit.jupiter.api.Assertions.*;
import com.finguard.compliance.core.ApplicantValidator.ApplicantInput;
import com.finguard.compliance.core.DocumentVerifier.*;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.Test;

class VerificationAndValidationTest {
    static final LocalDate TODAY = LocalDate.of(2026, 11, 30);
    static final String PAN = "ABCDE1234F";

    static ApplicantInput input(LocalDate dob, String doc, String num) {
        return new ApplicantInput("Priya Nair", dob, "IN", "IN", "12 MG Road, Indiranagar", "Bengaluru", "560038", doc, num);
    }

    @Test void validApplicant() {
        assertTrue(ApplicantValidator.validate(input(LocalDate.of(1991, 11, 2), "PAN", PAN), TODAY).isEmpty());
    }

    @Test void invalidApplicant() {
        Map<String, String> e = ApplicantValidator.validate(input(LocalDate.of(2012, 1, 1), "PAN", "BAD"), TODAY);
        assertTrue(e.containsKey("dateOfBirth"));       // under 18
        assertTrue(e.containsKey("docNumber"));
        var bad = new ApplicantInput("1234", null, "XX", "IN", "x", "", "12", "LIBRARY_CARD", "");
        Map<String, String> e2 = ApplicantValidator.validate(bad, TODAY);
        for (String k : new String[]{"fullName", "dateOfBirth", "nationality", "addressLine", "city", "postalCode", "docType"})
            assertTrue(e2.containsKey(k), k);
    }

    static Declared declared() { return new Declared("Priya Nair", LocalDate.of(1991, 11, 2), DocType.PAN, PAN); }

    @Test void cleanDocumentIsVerified() {
        var x = new IdentityFieldExtractor.Extracted("Priya Nair", LocalDate.of(1991, 11, 2), PAN, null, null, Map.of());
        var v = DocumentVerifier.verify(x, 88, DocType.PAN, declared(), TODAY, 65);
        assertEquals(Outcome.VERIFIED, v.outcome());
    }

    @Test void mismatchGoesToReview() {
        var x = new IdentityFieldExtractor.Extracted("Priya Nair", LocalDate.of(1991, 11, 3), PAN, null, null, Map.of());
        var v = DocumentVerifier.verify(x, 88, DocType.PAN, declared(), TODAY, 65);
        assertEquals(Outcome.NEEDS_REVIEW, v.outcome());
        assertTrue(v.checks().stream().anyMatch(c -> c.code().equals("DOB_MATCH") && c.status() == Status.WARN));
    }

    @Test void lowConfidenceOrMissingFieldGoesToReview() {
        var x = new IdentityFieldExtractor.Extracted("Priya Nair", null, PAN, null, null, Map.of());
        assertEquals(Outcome.NEEDS_REVIEW, DocumentVerifier.verify(x, 40, DocType.PAN, declared(), TODAY, 65).outcome());
    }

    @Test void expiredPassportIsRejected() {
        var d = new Declared("Priya Nair", LocalDate.of(1991, 11, 2), DocType.PASSPORT, "K1234567");
        var x = new IdentityFieldExtractor.Extracted("Priya Nair", LocalDate.of(1991, 11, 2), "K1234567", LocalDate.of(2025, 1, 1), null, Map.of());
        var v = DocumentVerifier.verify(x, 90, DocType.PASSPORT, d, TODAY, 65);
        assertEquals(Outcome.REJECTED, v.outcome());
        var soon = new IdentityFieldExtractor.Extracted("Priya Nair", LocalDate.of(1991, 11, 2), "K1234567", TODAY.plusDays(10), null, Map.of());
        assertEquals(Outcome.NEEDS_REVIEW, DocumentVerifier.verify(soon, 90, DocType.PASSPORT, d, TODAY, 65).outcome());
    }
}
