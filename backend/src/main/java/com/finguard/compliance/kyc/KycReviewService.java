package com.finguard.compliance.kyc;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.finguard.compliance.core.DocumentVerifier.Verification;
import com.finguard.compliance.core.IdentityFieldExtractor;
import com.finguard.compliance.infra.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;

/** Back-office: manual document review, OCR correction and the final onboarding decision. */
@ComplianceService
public class KycReviewService {

    public record DocContent(byte[] bytes, String contentType, String filename) {}
    public record Correction(String fullName, LocalDate dateOfBirth, String documentNumber, LocalDate expiryDate, String address) {}

    private static final String CASE_COLS = """
        id, user_id, state, aml_status, risk_level, full_name, date_of_birth, nationality, residence_country,
        address_line, city, postal_code, declared_doc_type, declared_doc_number_masked, kyc_risk_score, aml_risk_score,
        overall_risk_score, decision, decision_reason, decided_by, decided_at, submitted_at, created_at""";

    private final JdbcClient jdbc;
    private final CaseRepository cases;
    private final EncryptedDocumentStorage storage;
    private final DocumentOcrService ocr;
    private final KycDecisionService decisions;
    private final AuditLog audit;
    private final ObjectMapper mapper;

    public KycReviewService(JdbcClient jdbc, CaseRepository cases, EncryptedDocumentStorage storage, DocumentOcrService ocr,
                            KycDecisionService decisions, AuditLog audit, ObjectMapper mapper) {
        this.jdbc = jdbc; this.cases = cases; this.storage = storage; this.ocr = ocr;
        this.decisions = decisions; this.audit = audit; this.mapper = mapper;
    }

    public List<Map<String, Object>> listCases(String state) {
        String where = state == null || state.isBlank() ? "" : " WHERE state = :s";
        var q = jdbc.sql("SELECT id, user_id, state, aml_status, risk_level, overall_risk_score, full_name, declared_doc_type, submitted_at, updated_at FROM kyc_cases"
            + where + " ORDER BY updated_at DESC LIMIT 200");
        if (!where.isEmpty()) q = q.param("s", state.trim().toUpperCase());
        return q.query().listOfRows();
    }

    public Map<String, Object> caseDetail(UUID caseId) {
        cases.require(caseId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("case", jdbc.sql("SELECT " + CASE_COLS + " FROM kyc_cases WHERE id = :id").param("id", caseId).query().singleRow());
        out.put("documents", JsonRows.expandAll(jdbc.sql("""
            SELECT d.id, d.doc_type, d.original_filename, d.content_type, d.size_bytes, d.status, d.status_reason, d.needs_review,
                   d.uploaded_at, d.processed_at, d.reviewed_by, d.reviewed_at,
                   o.engine, o.mean_confidence, o.full_name AS ocr_full_name, o.date_of_birth AS ocr_date_of_birth,
                   o.document_number_masked AS ocr_document_number, o.document_expiry AS ocr_expiry, o.address AS ocr_address,
                   o.field_confidence::text AS field_confidence, o.checks::text AS checks, o.manually_corrected
            FROM kyc_documents d LEFT JOIN kyc_ocr_results o ON o.document_id = d.id
            WHERE d.case_id = :c ORDER BY d.uploaded_at""").param("c", caseId).query().listOfRows(),
            mapper, "field_confidence", "checks"));
        out.put("screenings", jdbc.sql("SELECT id, trigger_type, status, match_count, created_at FROM aml_screenings WHERE case_id = :c ORDER BY created_at DESC")
            .param("c", caseId).query().listOfRows());
        out.put("alerts", jdbc.sql("SELECT id, alert_type, severity, status, summary, assigned_to, resolution, created_at, resolved_at FROM aml_alerts WHERE case_id = :c ORDER BY created_at")
            .param("c", caseId).query().listOfRows());
        out.put("audit", JsonRows.expandAll(jdbc.sql("SELECT id, actor, action, detail::text AS detail, created_at FROM kyc_audit_log WHERE case_id = :c ORDER BY id DESC LIMIT 100")
            .param("c", caseId).query().listOfRows(), mapper, "detail"));
        return out;
    }

    /** The only code path that ever returns a document's bytes: admin-only and audited. */
    public DocContent readDocument(UUID documentId, String actor) {
        var rows = jdbc.sql("SELECT case_id, storage_key, content_type, original_filename FROM kyc_documents WHERE id = :id")
            .param("id", documentId).query().listOfRows();
        if (rows.isEmpty()) throw ComplianceException.notFound("Document");
        var row = rows.get(0);
        audit.record((UUID) row.get("case_id"), actor, "DOCUMENT_VIEWED", Map.of("documentId", documentId));
        return new DocContent(storage.load(row.get("storage_key").toString().trim()),
            row.get("content_type").toString(), row.get("original_filename").toString());
    }

    @Transactional
    public Verification correctOcr(UUID documentId, String actor, Correction c) {
        requireOpenDocument(documentId);
        return ocr.applyCorrection(documentId, actor,
            new IdentityFieldExtractor.Extracted(c.fullName(), c.dateOfBirth(), c.documentNumber(), c.expiryDate(), c.address(), Map.of()));
    }

    @Transactional
    public void verifyDocument(UUID documentId, String actor) {
        UUID caseId = requireOpenDocument(documentId);
        jdbc.sql("""
            UPDATE kyc_documents SET status = 'VERIFIED', needs_review = FALSE, status_reason = 'Verified by reviewer',
                reviewed_by = :a, reviewed_at = NOW() WHERE id = :id""").param("a", actor).param("id", documentId).update();
        audit.record(caseId, actor, "DOCUMENT_VERIFIED", Map.of("documentId", documentId));
        decisions.recompute(caseId, actor);
    }

    @Transactional
    public void rejectDocument(UUID documentId, String actor, String reason) {
        if (reason == null || reason.trim().length() < 5) throw ComplianceException.bad("REASON_REQUIRED", "Give a reason (min 5 characters)");
        UUID caseId = requireOpenDocument(documentId);
        jdbc.sql("""
            UPDATE kyc_documents SET status = 'REJECTED', needs_review = FALSE, status_reason = :r,
                reviewed_by = :a, reviewed_at = NOW() WHERE id = :id""")
            .param("r", reason.trim()).param("a", actor).param("id", documentId).update();
        audit.record(caseId, actor, "DOCUMENT_REJECTED", Map.of("documentId", documentId));
        decisions.recompute(caseId, actor);
    }

    /** Final human decision on a case waiting in MANUAL_REVIEW. */
    @Transactional
    public Map<String, Object> decide(UUID caseId, String actor, String decision, String note) {
        CaseRow c = cases.requireForUpdate(caseId);
        if (!c.state().equals("MANUAL_REVIEW"))
            throw ComplianceException.conflict("NOT_IN_REVIEW", "Only cases in MANUAL_REVIEW can be decided (state: " + c.state() + ")");
        String d = decision == null ? "" : decision.trim().toUpperCase();
        String n = note == null ? "" : note.trim();

        switch (d) {
            case "APPROVE" -> {
                long blocked = count("SELECT COUNT(*) FROM aml_matches WHERE case_id = :c AND list_type = 'SANCTIONS' AND disposition = 'TRUE_MATCH'", caseId);
                long open = count("SELECT COUNT(*) FROM aml_alerts WHERE case_id = :c AND status <> 'RESOLVED'", caseId);
                long verified = count("SELECT COUNT(*) FROM kyc_documents WHERE case_id = :c AND status = 'VERIFIED'", caseId);
                if (blocked > 0) throw ComplianceException.conflict("AML_BLOCKED", "Confirmed sanctions match: the case cannot be approved");
                if (open > 0) throw ComplianceException.conflict("OPEN_ALERTS", "Resolve all AML alerts before approving");
                if (verified == 0) throw ComplianceException.conflict("NO_VERIFIED_DOCUMENT", "At least one document must be verified");
                if (c.riskLevel().equals("HIGH") && n.length() < 15)
                    throw ComplianceException.bad("EDD_NOTE_REQUIRED", "High-risk customers need an enhanced-due-diligence note (min 15 characters)");
                jdbc.sql("""
                    UPDATE kyc_cases SET state = 'KYC_APPROVED', aml_status = 'CLEARED', decision = 'APPROVE', decision_reason = :n,
                        decided_by = :a, decided_at = NOW(), verified_at = NOW(), updated_at = NOW() WHERE id = :id""")
                    .param("n", reasonOrDefault(n, "Approved by reviewer")).param("a", actor).param("id", caseId).update();
            }
            case "REJECT" -> {
                if (n.length() < 5) throw ComplianceException.bad("REASON_REQUIRED", "A rejection reason is required");
                jdbc.sql("""
                    UPDATE kyc_cases SET state = 'KYC_REJECTED', decision = 'REJECT', decision_reason = :n,
                        decided_by = :a, decided_at = NOW(), verified_at = NULL, updated_at = NOW() WHERE id = :id""")
                    .param("n", n).param("a", actor).param("id", caseId).update();
            }
            case "REQUEST_RESUBMISSION" -> {
                if (n.length() < 5) throw ComplianceException.bad("REASON_REQUIRED", "Tell the customer what to resubmit");
                jdbc.sql("""
                    UPDATE kyc_cases SET state = 'PENDING', decision = 'RESUBMIT', decision_reason = :n,
                        decided_by = :a, decided_at = NOW(), updated_at = NOW() WHERE id = :id""")
                    .param("n", n).param("a", actor).param("id", caseId).update();
            }
            default -> throw ComplianceException.bad("INVALID_DECISION", "decision must be APPROVE, REJECT or REQUEST_RESUBMISSION");
        }
        audit.record(caseId, actor, "MANUAL_DECISION", Map.of("decision", d));
        return jdbc.sql("SELECT id, state, aml_status, risk_level, decision FROM kyc_cases WHERE id = :id").param("id", caseId).query().singleRow();
    }

    // ---------------------------------------------------------------- helpers

    private UUID requireOpenDocument(UUID documentId) {
        var rows = jdbc.sql("SELECT case_id, status FROM kyc_documents WHERE id = :id").param("id", documentId).query().listOfRows();
        if (rows.isEmpty()) throw ComplianceException.notFound("Document");
        UUID caseId = (UUID) rows.get(0).get("case_id");
        CaseRow c = cases.require(caseId);
        if (c.terminal()) throw ComplianceException.conflict("CASE_CLOSED", "The case is already closed");
        if (rows.get(0).get("status").equals("PENDING")) throw ComplianceException.conflict("NOT_PROCESSED", "Document has not been processed yet");
        return caseId;
    }

    private long count(String sql, UUID caseId) { return jdbc.sql(sql).param("c", caseId).query(Long.class).single(); }

    private static String reasonOrDefault(String n, String d) { return n.isEmpty() ? d : n; }
}
