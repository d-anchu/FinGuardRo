package com.finguard.compliance.kyc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finguard.compliance.aml.ScreeningService;
import com.finguard.compliance.core.CombinedDecisionEngine;
import com.finguard.compliance.core.CombinedDecisionEngine.AmlOutcome;
import com.finguard.compliance.core.CombinedDecisionEngine.Decision;
import com.finguard.compliance.core.CombinedDecisionEngine.KycOutcome;
import com.finguard.compliance.core.ListType;
import com.finguard.compliance.core.RiskScorer;
import com.finguard.compliance.core.RiskScorer.*;
import com.finguard.compliance.infra.AuditLog;
import com.finguard.compliance.infra.ComplianceService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The single place where "KYC result + AML result -> overall risk and onboarding decision" is computed and stored
 * on kyc_cases. Called after the pipeline, after any manual document action and after any AML alert is resolved.
 */
@ComplianceService
public class KycDecisionService {

    private record DocState(String status, boolean needsReview, String reviewedBy, JsonNode checks) {}

    private final JdbcClient jdbc;
    private final CaseRepository cases;
    private final ScreeningService screening;
    private final AuditLog audit;
    private final ObjectMapper mapper;

    @Value("${finguard.compliance.auto-approve-max-risk:LOW}")
    private Level maxAutoApprove;

    public KycDecisionService(JdbcClient jdbc, CaseRepository cases, ScreeningService screening, AuditLog audit, ObjectMapper mapper) {
        this.jdbc = jdbc; this.cases = cases; this.screening = screening; this.audit = audit; this.mapper = mapper;
    }

    @Transactional
    public void recompute(UUID caseId, String actor) {
        CaseRow c = cases.requireForUpdate(caseId);
        AmlOutcome aml = amlOutcome(caseId);

        if (c.terminal()) {                         // after a final decision only the AML status can still move
            refreshAmlStatus(c, aml, actor);
            return;
        }

        List<DocState> docs = docs(caseId);
        boolean inProgress = docs.stream().anyMatch(d ->
            d.status().equals("PENDING") || (d.status().equals("PROCESSING") && !d.needsReview()));
        if (inProgress) return;                     // pipeline has not finished yet

        long awaiting = docs.stream().filter(d -> d.status().equals("PROCESSING") && d.needsReview()).count();
        long verified = docs.stream().filter(d -> d.status().equals("VERIFIED")).count();
        KycOutcome kyc = awaiting > 0 ? KycOutcome.NEEDS_REVIEW
            : verified > 0 ? KycOutcome.VERIFIED
            : docs.isEmpty() ? KycOutcome.NEEDS_REVIEW : KycOutcome.DOCS_REJECTED;

        Assessment a = RiskScorer.assess(kycSignals(docs), amlSignals(caseId), screening.jurisdiction(c));
        Decision d = CombinedDecisionEngine.decide(kyc, aml, a.level(), maxAutoApprove);

        jdbc.sql("""
            UPDATE kyc_cases SET state = :state, aml_status = :aml, risk_level = :risk,
                kyc_risk_score = :k, aml_risk_score = :a, overall_risk_score = :o,
                decision = :dec, decision_reason = :why, decided_by = :by, decided_at = NOW(),
                verified_at = CASE WHEN :state = 'KYC_APPROVED' THEN NOW() ELSE NULL END, updated_at = NOW()
            WHERE id = :id""")
            .param("state", d.caseState()).param("aml", d.amlStatus()).param("risk", a.level().name())
            .param("k", a.kycScore()).param("a", a.amlScore()).param("o", a.overallScore())
            .param("dec", d.onboarding().name()).param("why", d.reason()).param("by", actor).param("id", caseId).update();

        audit.record(caseId, actor, "DECISION", Map.of("decision", d.onboarding().name(), "state", d.caseState(),
            "amlStatus", d.amlStatus(), "risk", a.level().name(), "kycScore", a.kycScore(), "amlScore", a.amlScore()));
    }

    // ---------------------------------------------------------------- inputs

    private List<DocState> docs(UUID caseId) {
        return jdbc.sql("""
            SELECT d.status, d.needs_review, d.reviewed_by, o.checks::text AS checks
            FROM kyc_documents d LEFT JOIN kyc_ocr_results o ON o.document_id = d.id WHERE d.case_id = :c""")
            .param("c", caseId)
            .query((rs, i) -> new DocState(rs.getString("status"), rs.getBoolean("needs_review"),
                rs.getString("reviewed_by"), parse(rs.getString("checks"))))
            .list();
    }

    private JsonNode parse(String json) {
        try { return json == null ? mapper.createArrayNode() : mapper.readTree(json); }
        catch (Exception e) { return mapper.createArrayNode(); }
    }

    /** Only documents judged by the machine count; a document a human verified has had its warnings resolved. */
    private KycSignals kycSignals(List<DocState> docs) {
        boolean low = false, name = false, dob = false, number = false, format = false;
        for (DocState d : docs) {
            if (d.reviewedBy() != null || d.status().equals("REJECTED")) continue;
            for (JsonNode ck : d.checks()) {
                if (!"WARN".equals(ck.path("status").asText())) continue;
                switch (ck.path("code").asText()) {
                    case "OCR_CONFIDENCE" -> low = true;
                    case "NAME_MATCH", "NAME_PRESENT" -> name = true;
                    case "DOB_MATCH", "DOB_PRESENT" -> dob = true;
                    case "NUMBER_MATCH" -> number = true;
                    case "NUMBER_FORMAT", "NUMBER_PRESENT" -> format = true;
                    default -> { }
                }
            }
        }
        return new KycSignals(low, name, dob, number, format);
    }

    private List<AmlSignal> amlSignals(UUID caseId) {
        List<AmlSignal> out = new ArrayList<>();
        jdbc.sql("SELECT list_type, score, disposition FROM aml_matches WHERE case_id = :c").param("c", caseId)
            .query((rs, i) -> new AmlSignal(ListType.valueOf(rs.getString("list_type")),
                rs.getBigDecimal("score").doubleValue(), Disposition.valueOf(rs.getString("disposition"))))
            .list().forEach(out::add);
        return out;
    }

    private AmlOutcome amlOutcome(UUID caseId) {
        long confirmedSanctions = jdbc.sql("""
            SELECT COUNT(*) FROM aml_matches WHERE case_id = :c AND list_type = 'SANCTIONS' AND disposition = 'TRUE_MATCH'""")
            .param("c", caseId).query(Long.class).single();
        if (confirmedSanctions > 0) return AmlOutcome.BLOCKED;
        long open = jdbc.sql("SELECT COUNT(*) FROM aml_alerts WHERE case_id = :c AND status <> 'RESOLVED'")
            .param("c", caseId).query(Long.class).single();
        return open > 0 ? AmlOutcome.REVIEW : AmlOutcome.CLEAR;
    }

    private void refreshAmlStatus(CaseRow c, AmlOutcome aml, String actor) {
        String status = switch (aml) { case CLEAR -> "CLEARED"; case REVIEW -> "REVIEW"; case BLOCKED -> "BLOCKED"; };
        if (status.equals(c.amlStatus())) return;
        jdbc.sql("UPDATE kyc_cases SET aml_status = :s, updated_at = NOW() WHERE id = :id")
            .param("s", status).param("id", c.id()).update();
        audit.record(c.id(), actor, "AML_STATUS_CHANGED", Map.of("from", c.amlStatus(), "to", status));
    }
}
