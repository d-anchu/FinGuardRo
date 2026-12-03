package com.finguard.compliance.core;

import static org.junit.jupiter.api.Assertions.*;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class IdentityFieldExtractorTest {
    static final LocalDate TODAY = LocalDate.of(2026, 11, 30);

    static List<OcrLine> lines(String... l) {
        return java.util.Arrays.stream(l).map(s -> new OcrLine(s, 90)).toList();
    }

    @Test void aadhaarFront() {
        String num = "23456789012" + Verhoeff.checkDigit("23456789012");
        String spaced = num.substring(0, 4) + " " + num.substring(4, 8) + " " + num.substring(8);
        var x = IdentityFieldExtractor.extract(lines("Government of India", "RAHUL KAMALESHWAR SHARMA",
            "DOB: 14/03/1994", "Male", spaced, "VID: 9123 4567 8901 2345"), DocType.AADHAAR, TODAY);
        assertEquals("Rahul Kamaleshwar Sharma", x.fullName());   // "Kamaleshwar" contains MALE - must still be a name
        assertEquals(LocalDate.of(1994, 3, 14), x.dateOfBirth());
        assertEquals(num, x.documentNumber());
        assertNull(x.expiryDate());
    }

    @Test void aadhaarPrefersChecksumValidOverVid() {
        String num = "23456789012" + Verhoeff.checkDigit("23456789012");
        var x = IdentityFieldExtractor.extract(lines("Asha Rao", "DOB: 01/01/1990",
            "9876 5432 1098 7654", num), DocType.AADHAAR, TODAY);
        assertEquals(num, x.documentNumber());
    }

    @Test void panCard() {
        var x = IdentityFieldExtractor.extract(lines("INCOME TAX DEPARTMENT", "Permanent Account Number", "ABCDE1234F",
            "Name", "PRIYA NAIR", "Father's Name", "SURESH NAIR", "Date of Birth", "02/11/1991"), DocType.PAN, TODAY);
        assertEquals("ABCDE1234F", x.documentNumber());
        assertEquals("Priya Nair", x.fullName());
        assertEquals(LocalDate.of(1991, 11, 2), x.dateOfBirth());
    }

    @Test void passport() {
        var x = IdentityFieldExtractor.extract(lines("REPUBLIC OF INDIA", "Passport No. K1234567", "Surname", "VERMA",
            "Given Name(s)", "ANIL KUMAR", "Date of Birth 05 MAR 1988", "Date of Issue 01/01/2020", "Date of Expiry 31/12/2029"),
            DocType.PASSPORT, TODAY);
        assertEquals("Anil Kumar Verma", x.fullName());
        assertEquals("K1234567", x.documentNumber());
        assertEquals(LocalDate.of(1988, 3, 5), x.dateOfBirth());
        assertEquals(LocalDate.of(2029, 12, 31), x.expiryDate());
    }

    @Test void drivingLicenceAndAddress() {
        var x = IdentityFieldExtractor.extract(lines("Driving Licence", "DL No: KA01 20110012345", "Name: MEERA IYER",
            "DOB: 10-10-1990", "Valid Till: 09-10-2030", "Address: 12 MG Road", "Indiranagar, Bengaluru 560038", "Sign:"),
            DocType.DRIVING_LICENCE, TODAY);
        assertEquals("KA0120110012345", x.documentNumber());
        assertEquals(LocalDate.of(2030, 10, 9), x.expiryDate());
        assertEquals("12 MG Road, Indiranagar, Bengaluru 560038", x.address());
    }

    @Test void missingFieldsStayNull() {
        var x = IdentityFieldExtractor.extract(lines("blurry", "###"), DocType.PASSPORT, TODAY);
        assertNull(x.fullName()); assertNull(x.dateOfBirth()); assertNull(x.documentNumber()); assertNull(x.expiryDate());
    }

    @Test void fieldConfidenceFollowsSourceLine() {
        var l = List.of(new OcrLine("Name: ASHA RAO", 55), new OcrLine("DOB: 01/01/1990", 91));
        var x = IdentityFieldExtractor.extract(l, DocType.VOTER_ID, TODAY);
        assertEquals(55.0, x.fieldConfidence().get("fullName"), 0.001);
        assertEquals(91.0, x.fieldConfidence().get("dateOfBirth"), 0.001);
    }
}
