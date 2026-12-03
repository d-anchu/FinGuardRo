package com.finguard.compliance.infra;

import org.springframework.beans.factory.annotation.Value;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Stores identity documents as AES-256-GCM encrypted blobs under an opaque random key.
 * The directory is outside every web root and nothing serves it: the only way to read a document is
 * KycReviewService.readDocument(), which is admin-only and audited.
 */
@ComplianceService
public class EncryptedDocumentStorage {

    private static final Pattern KEY = Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");

    private final CryptoService crypto;
    private final Path dir;

    public EncryptedDocumentStorage(CryptoService crypto,
                                    @Value("${finguard.compliance.storage-dir:./data/kyc-docs}") String storageDir) {
        this.crypto = crypto;
        this.dir = Paths.get(storageDir).toAbsolutePath().normalize();
        try {
            Files.createDirectories(dir);
            try { Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------")); }
            catch (UnsupportedOperationException ignored) { /* Windows: rely on directory ACLs */ }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot create document storage directory " + dir, e);
        }
    }

    public String store(byte[] plain) {
        String key = UUID.randomUUID().toString();
        Path tmp = dir.resolve(key + ".tmp"), dst = dir.resolve(key + ".enc");
        try {
            Files.write(tmp, crypto.encrypt(plain), StandardOpenOption.CREATE_NEW);
            Files.move(tmp, dst, StandardCopyOption.ATOMIC_MOVE);
            return key;
        } catch (IOException e) {
            try { Files.deleteIfExists(tmp); } catch (IOException ignored) { }
            throw new UncheckedIOException("Failed to store document", e);
        }
    }

    public byte[] load(String key) {
        try { return crypto.decrypt(Files.readAllBytes(path(key))); }
        catch (IOException e) { throw new UncheckedIOException("Failed to read document", e); }
    }

    public void delete(String key) {
        try { Files.deleteIfExists(path(key)); }
        catch (IOException e) { throw new UncheckedIOException("Failed to delete document", e); }
    }

    private Path path(String key) {
        if (key == null || !KEY.matcher(key).matches()) throw new IllegalArgumentException("Invalid storage key");
        return dir.resolve(key + ".enc");        // key is a validated UUID: no path traversal possible
    }
}
