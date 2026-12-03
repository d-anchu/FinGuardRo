package com.finguard.compliance.infra;

import org.springframework.beans.factory.annotation.Value;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * AES-256-GCM encryption for documents / raw OCR text, and HMAC-SHA256 for identity-number fingerprints.
 * The key comes from KYC_STORAGE_KEY (base64, 32 bytes) - never from source control.
 */
@ComplianceService
public class CryptoService {

    private static final int IV_LEN = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec aesKey;
    private final byte[] hmacKey;
    private final SecureRandom random = new SecureRandom();

    public CryptoService(@Value("${finguard.compliance.storage-key:}") String base64Key) {
        if (base64Key == null || base64Key.isBlank()) {
            throw new IllegalStateException(
                "KYC_STORAGE_KEY is not set. Generate one with:  openssl rand -base64 32");
        }
        byte[] key = Base64.getDecoder().decode(base64Key.trim());
        if (key.length != 32) throw new IllegalStateException("KYC_STORAGE_KEY must decode to exactly 32 bytes");
        this.aesKey = new SecretKeySpec(key, "AES");
        this.hmacKey = hmac(key, "finguard-docnumber-v1".getBytes(StandardCharsets.UTF_8));
    }

    /** Output layout: 12-byte IV followed by ciphertext + GCM tag. */
    public byte[] encrypt(byte[] plain) {
        try {
            byte[] iv = new byte[IV_LEN];
            random.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, aesKey, new GCMParameterSpec(TAG_BITS, iv));
            byte[] ct = c.doFinal(plain);
            return ByteBuffer.allocate(IV_LEN + ct.length).put(iv).put(ct).array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Encryption failed", e);
        }
    }

    public byte[] decrypt(byte[] blob) {
        try {
            ByteBuffer bb = ByteBuffer.wrap(blob);
            byte[] iv = new byte[IV_LEN];
            bb.get(iv);
            byte[] ct = new byte[bb.remaining()];
            bb.get(ct);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, aesKey, new GCMParameterSpec(TAG_BITS, iv));
            return c.doFinal(ct);
        } catch (GeneralSecurityException | RuntimeException e) {
            throw new IllegalStateException("Decryption failed (wrong key or tampered data)", e);
        }
    }

    /** Stable fingerprint of a normalised identity number - detects duplicate identities without storing the number. */
    public String fingerprint(String normalizedNumber) {
        return HexFormat.of().formatHex(hmac(hmacKey, normalizedNumber.getBytes(StandardCharsets.UTF_8)));
    }

    private static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key, "HmacSHA256"));
            return m.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
