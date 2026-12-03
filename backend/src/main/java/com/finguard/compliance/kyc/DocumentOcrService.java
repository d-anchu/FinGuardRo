package com.finguard.compliance.kyc;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finguard.compliance.core.*;
import com.finguard.compliance.core.DocumentVerifier.Check;
import com.finguard.compliance.core.DocumentVerifier.Declared;
import com.finguard.compliance.core.DocumentVerifier.Outcome;
import com.finguard.compliance.core.DocumentVerifier.Status;
import com.finguard.compliance.core.DocumentVerifier.Verification;
import com.finguard.compliance.infra.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Document verification workflow:  PENDING -> PROCESSING -> VERIFIED | REJECTED
 * (PROCESSING with needs_review = true means the automatic checks passed to a human).
 *
 * Steps: decrypt -> PDF to images -> preprocess -> Tesseract -> extract fields -> compare with the application
 * -> store fields (document number masked, raw text encrypted) + per-field confidence + check results.
 */
@ComplianceService
public class DocumentOcrService {

    private static final Logger log = LoggerFactory.getLogger(DocumentOcrService.class);

    private final JdbcClient jdbc;
    private final EncryptedDocumentStorage storage;
    private final CryptoService crypto;
    private final OcrEngine ocr;
    private final ObjectMapper mapper;
    private final AuditLog audit;
    private final CaseRepository cases;

    @Value("${finguard.compliance.ocr-min-confidence:65}")
    private double minConfidence;

    public DocumentOcrService(JdbcClient jdbc, EncryptedDocumentStorage storage, CryptoService crypto, OcrEngine ocr,
                              ObjectMapper mapper, AuditLog audit, CaseRepository cases) {
        this.jdbc = jdbc; this.storage = storage; this.crypto = crypto; this.ocr = ocr;
        this.mapper = mapper; this.audit = audit; this.cases = cases;
    }

    private record DocRow(UUID id, UUID caseId, DocType type, String contentType, String storageKey, String status) {}

    private DocRow loadDoc(UUID id) {
        return jdbc.sql("SELECT id, case_id, doc_type, content_type, storage_key, status FROM kyc_documents WHERE id = :id")
            .param("id", id)
            .query((rs, i) -> new DocRow(rs.getObject("id", UUID.class), rs.getObject("case_id", UUID.class),
                DocType.valueOf(rs.getString("doc_type")), rs.getString("content_type"),
                rs.getString("storage_key").trim(), rs.getString("status")))
            .optional().orElseThrow(() -> ComplianceException.notFound("Document"));
    }

    @Transactional
    public void process(UUID documentId) {
        DocRow d = loadDoc(documentId);
        if (!"PENDING".equals(d.status())) return;                      // idempotent
        CaseRow c = cases.require(d.caseId());
        jdbc.sql("UPDATE kyc_documents SET status = 'PROCESSING' WHERE id = :id").param("id", documentId).update();

        FileSignature sig = d.contentType().equals("application/pdf") ? FileSignature.PDF
            : d.contentType().equals("image/png") ? FileSignature.PNG : FileSignature.JPEG;
        OcrEngine.OcrOutput out;
        try {
            out = ocr.recognise(DocumentImages.toImages(storage.load(d.storageKey()), sig));
        } catch (OcrEngine.OcrUnavailableException | IOException e) {
            log.warn("OCR unavailable for document {}: {}", documentId, e.getMessage());
            holdForManualEntry(d, "Automatic text extraction failed - reviewer must enter the details");
            return;
        }

        var extracted = IdentityFieldExtractor.extract(out.lines(), d.type(), LocalDate.now(ZoneOffset.UTC));
        Verification v = verify(extracted, out.meanConfidence(), d, c);
        String rawText = out.lines().stream().map(OcrLine::text).collect(Collectors.joining("\n"));
        saveOcr(documentId, out.engine(), out.meanConfidence(), rawText, extracted, d.type(), v, false, null);
        applyOutcome(documentId, v);
        audit.record(d.caseId(), "SYSTEM", "DOCUMENT_PROCESSED",
            Map.of("documentId", documentId, "outcome", v.outcome().name(), "confidence", Math.round(out.meanConfidence())));
    }

    /** Reviewer typed the correct values: store them, re-run the checks, leave the final verify/reject to the reviewer. */
    @Transactional
    public Verification applyCorrection(UUID documentId, String actor, IdentityFieldExtractor.Extracted corrected) {
        DocRow d = loadDoc(documentId);
        CaseRow c = cases.require(d.caseId());
        if (c.terminal()) throw ComplianceException.conflict("CASE_CLOSED", "The case is already closed");
        if (corrected.documentNumber() == null || !DocumentNumbers.isValid(d.type(), corrected.documentNumber()))
            throw ComplianceException.bad("INVALID_NUMBER", "Not a valid " + d.type() + " number");
        if (corrected.fullName() == null || corrected.fullName().isBlank() || corrected.dateOfBirth() == null)
            throw ComplianceException.bad("INCOMPLETE", "Full name and date of birth are required");
        if (d.type().hasExpiry() && corrected.expiryDate() == null)
            throw ComplianceException.bad("INCOMPLETE", "Expiry date is required for " + d.type());

        Verification v = verify(corrected, 100.0, d, c);                  // human-entered values = full confidence
        saveOcr(documentId, "manual", 100.0, null, corrected, d.type(), v, true, actor);
        jdbc.sql("UPDATE kyc_documents SET needs_review = TRUE WHERE id = :id AND status = 'PROCESSING'")
            .param("id", documentId).update();
        audit.record(d.caseId(), actor, "OCR_CORRECTED", Map.of("documentId", documentId, "outcome", v.outcome().name()));
        return v;
    }

    private Verification verify(IdentityFieldExtractor.Extracted x, double confidence, DocRow d, CaseRow c) {
        // The declared document number is stored only as an HMAC fingerprint, so compare fingerprints and hand the
        // verifier the extracted number when they agree (or a value that can never match when they do not).
        String declaredNumber = "\u0000NO-MATCH";
        if (x.documentNumber() != null && c.declaredDocNumberHmac() != null
            && crypto.fingerprint(DocumentNumbers.normalize(x.documentNumber())).equals(c.declaredDocNumberHmac())) {
            declaredNumber = DocumentNumbers.normalize(x.documentNumber());
        }
        return DocumentVerifier.verify(x, confidence, d.type(),
            new Declared(c.fullName(), c.dateOfBirth(), c.declaredDocType(), declaredNumber),
            LocalDate.now(ZoneOffset.UTC), minConfidence);
    }

    private void saveOcr(UUID docId, String engine, double confidence, String rawText,
                         IdentityFieldExtractor.Extracted x, DocType type, Verification v, boolean manual, String actor) {
        Map<String, Double> fieldConf = manual
            ? Map.of("fullName", 100.0, "dateOfBirth", 100.0, "documentNumber", 100.0, "expiryDate", 100.0, "address", 100.0)
            : x.fieldConfidence();
        jdbc.sql("""
            INSERT INTO kyc_ocr_results (id, document_id, engine, mean_confidence, raw_text_enc, full_name, date_of_birth,
                document_number_masked, document_expiry, address, field_confidence, checks, manually_corrected, corrected_by, corrected_at)
            VALUES (:id, :doc, :engine, :conf, :raw, :name, :dob, :num, :exp, :addr, CAST(:fc AS jsonb), CAST(:checks AS jsonb),
                :manual, :actor, CASE WHEN :manual THEN NOW() END)
            ON CONFLICT (document_id) DO UPDATE SET engine = EXCLUDED.engine, mean_confidence = EXCLUDED.mean_confidence,
                raw_text_enc = COALESCE(EXCLUDED.raw_text_enc, kyc_ocr_results.raw_text_enc),
                full_name = EXCLUDED.full_name, date_of_birth = EXCLUDED.date_of_birth,
                document_number_masked = EXCLUDED.document_number_masked, document_expiry = EXCLUDED.document_expiry,
                address = EXCLUDED.address, field_confidence = EXCLUDED.field_confidence, checks = EXCLUDED.checks,
                manually_corrected = EXCLUDED.manually_corrected, corrected_by = EXCLUDED.corrected_by,
                corrected_at = EXCLUDED.corrected_at
            """)
            .param("id", UUID.randomUUID()).param("doc", docId).param("engine", engine)
            .param("conf", Math.round(confidence * 100.0) / 100.0)
            .param("raw", rawText == null ? null : crypto.encrypt(rawText.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
            .param("name", x.fullName()).param("dob", x.dateOfBirth())
            .param("num", x.documentNumber() == null ? null : DocumentNumbers.mask(type, x.documentNumber()))
            .param("exp", x.expiryDate()).param("addr", x.address())
            .param("fc", json(fieldConf)).param("checks", json(v.checks()))
            .param("manual", manual).param("actor", actor)
            .update();
    }

    private void applyOutcome(UUID docId, Verification v) {
        switch (v.outcome()) {
            case VERIFIED -> jdbc.sql("UPDATE kyc_documents SET status='VERIFIED', needs_review=FALSE, status_reason=:r, processed_at=NOW() WHERE id=:id")
                .param("r", v.reason()).param("id", docId).update();
            case REJECTED -> jdbc.sql("UPDATE kyc_documents SET status='REJECTED', needs_review=FALSE, status_reason=:r, processed_at=NOW() WHERE id=:id")
                .param("r", v.reason()).param("id", docId).update();
            case NEEDS_REVIEW -> jdbc.sql("UPDATE kyc_documents SET status='PROCESSING', needs_review=TRUE, status_reason=:r, processed_at=NOW() WHERE id=:id")
                .param("r", truncate(warnings(v))).param("id", docId).update();
        }
    }

    private void holdForManualEntry(DocRow d, String reason) {
        jdbc.sql("UPDATE kyc_documents SET status='PROCESSING', needs_review=TRUE, status_reason=:r, processed_at=NOW() WHERE id=:id")
            .param("r", reason).param("id", d.id()).update();
        audit.record(d.caseId(), "SYSTEM", "OCR_UNAVAILABLE", Map.of("documentId", d.id()));
    }

    private static String warnings(Verification v) {
        String w = v.checks().stream().filter(c -> c.status() == Status.WARN).map(Check::detail).collect(Collectors.joining("; "));
        return w.isEmpty() ? v.reason() : w;
    }

    private static String truncate(String s) { return s.length() <= 300 ? s : s.substring(0, 297) + "..."; }

    private String json(Object o) {
        try { return mapper.writeValueAsString(o); }
        catch (JsonProcessingException e) { throw new ComplianceException(HttpStatus.INTERNAL_SERVER_ERROR, "SERIALIZATION", "Internal error"); }
    }
}
