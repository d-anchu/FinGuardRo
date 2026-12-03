package com.finguard.compliance.core;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class DocumentNumbersTest {
    @Test void verhoeffKnownVector() { assertTrue(Verhoeff.isValid("2363")); assertFalse(Verhoeff.isValid("2364")); }

    @Test void aadhaarChecksum() {
        String payload = "23456789012";
        String ok = payload + Verhoeff.checkDigit(payload);
        assertTrue(DocumentNumbers.isValid(DocType.AADHAAR, ok));
        assertTrue(DocumentNumbers.isValid(DocType.AADHAAR, ok.substring(0, 4) + " " + ok.substring(4, 8) + " " + ok.substring(8)));
        String bad = payload + ((Verhoeff.checkDigit(payload) + 1) % 10);
        assertFalse(DocumentNumbers.isValid(DocType.AADHAAR, bad));
        assertFalse(DocumentNumbers.isValid(DocType.AADHAAR, "123456789012"));   // cannot start with 1
    }

    @Test void otherFormats() {
        assertTrue(DocumentNumbers.isValid(DocType.PAN, "abcde1234f"));
        assertFalse(DocumentNumbers.isValid(DocType.PAN, "ABCD12345F"));
        assertTrue(DocumentNumbers.isValid(DocType.PASSPORT, "K1234567"));
        assertTrue(DocumentNumbers.isValid(DocType.DRIVING_LICENCE, "KA01 2011 0012345"));
        assertTrue(DocumentNumbers.isValid(DocType.VOTER_ID, "ABC1234567"));
        assertFalse(DocumentNumbers.isValid(DocType.VOTER_ID, "AB12345678"));
    }

    @Test void masking() {
        assertEquals("XXXX XXXX 9012", DocumentNumbers.mask(DocType.AADHAAR, "234567890129".substring(0, 8) + "9012"));
        assertEquals("XXXXXX234F", DocumentNumbers.mask(DocType.PAN, "ABCDE1234F"));
    }

    @Test void fileSignature() {
        assertEquals(FileSignature.PDF, FileSignature.detect("%PDF-1.7 xxxx".getBytes()));
        assertEquals(FileSignature.PNG, FileSignature.detect(new byte[]{(byte)0x89,'P','N','G',0x0D,0x0A,0x1A,0x0A,0}));
        assertEquals(FileSignature.JPEG, FileSignature.detect(new byte[]{(byte)0xFF,(byte)0xD8,(byte)0xFF,(byte)0xE0,0,0,0,0}));
        assertEquals(FileSignature.UNKNOWN, FileSignature.detect("MZ.exe.exe.exe".getBytes()));
    }
}
