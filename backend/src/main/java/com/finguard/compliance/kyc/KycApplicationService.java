package com.finguard.compliance.kyc;

import com.finguard.compliance.core.*;
import com.finguard.compliance.core.ApplicantValidator.ApplicantInput;
import com.finguard.compliance.infra.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.*;

/** Customer side of KYC: identity submission, document upload, submit, status. */
@ComplianceService
public class KycApplicationService {

    public static final long MAX_FILE_BYTES = 5L * 1024 * 1024;
    public static final int MAX_DOCUMENTS = 6;

    public record DocView(UUID id, String docType, String filename, String contentType, long sizeBytes,
                          String status, String message) {}
    public record StatusView(String status, String message, String fullName, String documentType,
                             String documentNumberMasked, List<DocView> documents) {}

    private final JdbcClient jdbc;
    private final CaseRepository cases;
    private final CryptoService crypto;
    private final EncryptedDocumentStorage storage;
    private final AuditLog audit;
    private final ApplicationEventPublisher events;

    public KycApplicationService(JdbcClient jdbc, CaseRepository cases, CryptoService crypto,
                                 EncryptedDocumentStorage storage, AuditLog audit, ApplicationEventPublisher events) {
        this.jdbc = jdbc; this.cases = cases; this.crypto = crypto; this.storage = storage; this.audit = audit; this.events = events;
    }

    // ---------------------------------------------------------------- application

    @Transactional
    public StatusView saveApplication(UUID userId, ApplicantInput in) {
        Map<String, String> errors = ApplicantValidator.validate(in, LocalDate.now(ZoneOffset.UTC));
        if (!errors.isEmpty())
            throw new ComplianceException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Please correct the highlighted fields", errors);

        DocType type = ApplicantValidator.parseDocType(in.docType());
        String number = DocumentNumbers.normalize(in.docNumber());
        String masked = DocumentNumbers.mask(type, number);
        String fingerprint = crypto.fingerprint(number);

        Optional<CaseRow> existing = cases.latestForUser(userId);
        try {
            if (existing.isPresent() && existing.get().state().equals("PENDING")) {
                jdbc.sql("""
                    UPDATE kyc_cases SET full_name = :n, date_of_birth = :dob, nationality = :nat, residence_country = :res,
                        address_line = :addr, city = :city, postal_code = :pin, declared_doc_type = :dt,
                        declared_doc_number_masked = :mask, declared_doc_number_hmac = :h, updated_at = NOW()
                    WHERE id = :id""")
                    .param("n", in.fullName().trim()).param("dob", in.dateOfBirth())
                    .param("nat", in.nationality().trim().toUpperCase()).param("res", in.residenceCountry().trim().toUpperCase())
                    .param("addr", in.addressLine().trim()).param("city", in.city().trim()).param("pin", in.postalCode().trim())
                    .param("dt", type.name()).param("mask", masked).param("h", fingerprint).param("id", existing.get().id()).update();
                audit.record(existing.get().id(), userId.toString(), "APPLICATION_UPDATED", Map.of());
            } else if (existing.isPresent() && !existing.get().state().equals("KYC_REJECTED")) {
                throw ComplianceException.conflict("APPLICATION_LOCKED", "Your application has already been submitted");
            } else {
                UUID id = UUID.randomUUID();
                jdbc.sql("""
                    INSERT INTO kyc_cases (id, user_id, full_name, date_of_birth, nationality, residence_country, address_line,
                        city, postal_code, declared_doc_type, declared_doc_number_masked, declared_doc_number_hmac)
                    VALUES (:id, :u, :n, :dob, :nat, :res, :addr, :city, :pin, :dt, :mask, :h)""")
                    .param("id", id).param("u", userId).param("n", in.fullName().trim()).param("dob", in.dateOfBirth())
                    .param("nat", in.nationality().trim().toUpperCase()).param("res", in.residenceCountry().trim().toUpperCase())
                    .param("addr", in.addressLine().trim()).param("city", in.city().trim()).param("pin", in.postalCode().trim())
                    .param("dt", type.name()).param("mask", masked).param("h", fingerprint).update();
                audit.record(id, userId.toString(), "APPLICATION_CREATED", Map.of());
            }
        } catch (DuplicateKeyException e) {
            throw ComplianceException.conflict("DUPLICATE_IDENTITY", "This identity document is already registered to another account");
        }
        return status(userId);
    }

    // ---------------------------------------------------------------- documents

    @Transactional
    public DocView addDocument(UUID userId, String docTypeText, MultipartFile file) {
        CaseRow c = cases.latestForUser(userId)
            .orElseThrow(() -> ComplianceException.bad("NO_APPLICATION", "Save your identity details first"));
        if (!c.state().equals("PENDING"))
            throw ComplianceException.conflict("NOT_EDITABLE", "Documents can only be added before submission");
        DocType type = ApplicantValidator.parseDocType(docTypeText);
        if (type == null) throw ComplianceException.bad("INVALID_DOC_TYPE", "Unknown document type");
        if (file == null || file.isEmpty()) throw ComplianceException.bad("INVALID_FILE", "No file uploaded");
        if (file.getSize() > MAX_FILE_BYTES) throw new ComplianceException(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE", "Maximum file size is 5 MB");

        byte[] bytes;
        try { bytes = file.getBytes(); } catch (IOException e) { throw ComplianceException.bad("INVALID_FILE", "File could not be read"); }
        FileSignature sig = FileSignature.detect(bytes);                 // real type from magic bytes, not the client header
        if (sig == FileSignature.UNKNOWN) throw ComplianceException.bad("INVALID_FILE", "Only PDF, JPG and PNG files are accepted");
        DocumentImages.assertIntact(bytes, sig);

        String sha = sha256(bytes);
        if (jdbc.sql("SELECT COUNT(*) FROM kyc_documents WHERE case_id = :c").param("c", c.id()).query(Long.class).single() >= MAX_DOCUMENTS)
            throw ComplianceException.conflict("TOO_MANY_DOCUMENTS", "Maximum " + MAX_DOCUMENTS + " documents per application");
        if (jdbc.sql("SELECT COUNT(*) FROM kyc_documents WHERE case_id = :c AND sha256 = :h").param("c", c.id()).param("h", sha)
                .query(Long.class).single() > 0)
            throw ComplianceException.conflict("DUPLICATE_FILE", "This file was already uploaded");

        UUID id = UUID.randomUUID();
        String key = storage.store(bytes);
        try {
            jdbc.sql("""
                INSERT INTO kyc_documents (id, case_id, user_id, doc_type, original_filename, content_type, size_bytes, sha256, storage_key)
                VALUES (:id, :c, :u, :t, :f, :ct, :sz, :h, :k)""")
                .param("id", id).param("c", c.id()).param("u", userId).param("t", type.name())
                .param("f", safeName(file.getOriginalFilename())).param("ct", sig.mime()).param("sz", bytes.length)
                .param("h", sha).param("k", key).update();
        } catch (RuntimeException e) {
            storage.delete(key);                                          // no orphaned encrypted blobs
            throw e;
        }
        audit.record(c.id(), userId.toString(), "DOCUMENT_UPLOADED", Map.of("documentId", id, "type", type.name()));
        return new DocView(id, type.name(), safeName(file.getOriginalFilename()), sig.mime(), bytes.length, "PENDING", null);
    }

    @Transactional
    public void deleteDocument(UUID userId, UUID documentId) {
        CaseRow c = cases.latestForUser(userId).orElseThrow(() -> ComplianceException.notFound("Application"));
        if (!c.state().equals("PENDING")) throw ComplianceException.conflict("NOT_EDITABLE", "Documents can only be removed before submission");
        Optional<String> key = jdbc.sql("""
            SELECT storage_key FROM kyc_documents WHERE id = :d AND case_id = :c AND status IN ('PENDING','REJECTED')""")
            .param("d", documentId).param("c", c.id()).query(String.class).optional();
        String k = key.orElseThrow(() -> ComplianceException.notFound("Document")).trim();
        jdbc.sql("DELETE FROM kyc_documents WHERE id = :d").param("d", documentId).update();
        storage.delete(k);
        audit.record(c.id(), userId.toString(), "DOCUMENT_DELETED", Map.of("documentId", documentId));
    }

    // ---------------------------------------------------------------- submit

    @Transactional
    public StatusView submit(UUID userId) {
        CaseRow c = cases.latestForUser(userId).orElseThrow(() -> ComplianceException.bad("NO_APPLICATION", "Save your identity details first"));
        if (!c.state().equals("PENDING")) throw ComplianceException.conflict("NOT_EDITABLE", "Application already submitted");
        if (c.fullName() == null || c.dateOfBirth() == null || c.declaredDocType() == null)
            throw ComplianceException.bad("INCOMPLETE", "Identity details are incomplete");
        if (Period.between(c.dateOfBirth(), LocalDate.now(ZoneOffset.UTC)).getYears() < ApplicantValidator.MIN_AGE)
            throw ComplianceException.bad("UNDERAGE", "You must be at least " + ApplicantValidator.MIN_AGE);
        long fresh = jdbc.sql("SELECT COUNT(*) FROM kyc_documents WHERE case_id = :c AND status = 'PENDING'")
            .param("c", c.id()).query(Long.class).single();
        if (fresh == 0) throw ComplianceException.bad("NO_DOCUMENTS", "Upload at least one identity document");

        jdbc.sql("UPDATE kyc_cases SET state = 'SUBMITTED', submitted_at = NOW(), updated_at = NOW() WHERE id = :id")
            .param("id", c.id()).update();
        audit.record(c.id(), userId.toString(), "SUBMITTED", Map.of());
        events.publishEvent(new KycSubmittedEvent(c.id()));              // pipeline starts after this transaction commits
        return status(userId);
    }

    // ---------------------------------------------------------------- status (customer-safe)

    /** Deliberately reveals nothing about AML screening or the reason for a rejection (no tipping-off). */
    public StatusView status(UUID userId) {
        Optional<CaseRow> opt = cases.latestForUser(userId);
        if (opt.isEmpty())
            return new StatusView("NOT_STARTED", "Start your identity verification to unlock payments.", null, null, null, List.of());
        CaseRow c = opt.get();
        List<DocView> docs = jdbc.sql("""
            SELECT id, doc_type, original_filename, content_type, size_bytes, status, status_reason, needs_review
            FROM kyc_documents WHERE case_id = :c ORDER BY uploaded_at""")
            .param("c", c.id())
            .query((rs, i) -> {
                String st = rs.getString("status");
                String msg = st.equals("REJECTED") ? rs.getString("status_reason") : null;
                return new DocView(rs.getObject("id", UUID.class), rs.getString("doc_type"), rs.getString("original_filename"),
                    rs.getString("content_type"), rs.getLong("size_bytes"), st, msg);
            }).list();
        boolean anyRejected = docs.stream().anyMatch(d -> d.status().equals("REJECTED"));

        String[] s = switch (c.state()) {
            case "PENDING" -> anyRejected
                ? new String[]{"ACTION_REQUIRED", "One or more documents could not be accepted. Please upload a new document and submit again."}
                : new String[]{"DRAFT", "Complete your details, upload an identity document and submit."};
            case "SUBMITTED", "PROCESSING" -> new String[]{"IN_PROGRESS", "We are checking your documents. This usually takes a few minutes."};
            case "MANUAL_REVIEW" -> new String[]{"UNDER_REVIEW", "Your application is being reviewed by our team."};
            case "KYC_APPROVED" -> c.amlStatus().equals("CLEARED")
                ? new String[]{"APPROVED", "You are verified."}
                : new String[]{"UNDER_REVIEW", "Your account is under review. Payments are temporarily unavailable."};
            default -> new String[]{"REJECTED", "We could not verify your identity. Please contact support."};
        };
        return new StatusView(s[0], s[1], c.fullName(),
            c.declaredDocType() == null ? null : c.declaredDocType().name(), c.declaredDocNumberMasked(), docs);
    }

    // ---------------------------------------------------------------- helpers

    private static String sha256(byte[] b) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b)); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static String safeName(String name) {
        String n = name == null ? "document" : name.replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}<>:\"|?*]", "_").trim();
        if (n.isEmpty()) n = "document";
        return n.length() <= 120 ? n : n.substring(0, 120);
    }
}
