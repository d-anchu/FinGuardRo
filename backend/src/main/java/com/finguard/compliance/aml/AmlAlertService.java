package com.finguard.compliance.aml;

import com.finguard.compliance.infra.AuditLog;
import com.finguard.compliance.infra.ComplianceException;
import com.finguard.compliance.infra.ComplianceService;
import com.finguard.compliance.kyc.KycDecisionService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/** AML alert queue and case investigation: assign, note, escalate, resolve. */
@ComplianceService
public class AmlAlertService {

    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final KycDecisionService decisions;

    public AmlAlertService(JdbcClient jdbc, AuditLog audit, KycDecisionService decisions) {
        this.jdbc = jdbc; this.audit = audit; this.decisions = decisions;
    }

    public List<Map<String, Object>> list(String status) {
        String where = status == null || status.isBlank() ? "WHERE a.status <> 'RESOLVED'" : "WHERE a.status = :s";
        var q = jdbc.sql("""
            SELECT a.id, a.case_id, a.alert_type, a.severity, a.status, a.summary, a.assigned_to, a.resolution, a.created_at, a.resolved_at
            FROM aml_alerts a """ + where + """
             ORDER BY CASE a.severity WHEN 'CRITICAL' THEN 0 WHEN 'HIGH' THEN 1 WHEN 'MEDIUM' THEN 2 ELSE 3 END, a.created_at LIMIT 200""");
        if (!where.contains("<>")) q = q.param("s", status.trim().toUpperCase());
        return q.query().listOfRows();
    }

    public Map<String, Object> detail(UUID alertId) {
        var rows = jdbc.sql("""
            SELECT a.*, c.full_name AS customer_name, c.date_of_birth AS customer_dob, c.nationality, c.residence_country, c.state AS case_state
            FROM aml_alerts a JOIN kyc_cases c ON c.id = a.case_id WHERE a.id = :id""").param("id", alertId).query().listOfRows();
        if (rows.isEmpty()) throw ComplianceException.notFound("Alert");
        Map<String, Object> out = new LinkedHashMap<>(rows.get(0));
        out.put("matches", jdbc.sql("""
            SELECT m.id, m.list_type, m.score, m.matched_name, m.dob_relation, m.disposition,
                   w.name AS list_name, w.aliases, w.date_of_birth AS list_dob, w.country AS list_country,
                   w.source, w.category, w.detail
            FROM aml_matches m JOIN watchlist_entries w ON w.id = m.entry_id WHERE m.alert_id = :id""")
            .param("id", alertId).query().listOfRows());
        out.put("notes", jdbc.sql("SELECT author, note, created_at FROM aml_alert_notes WHERE alert_id = :id ORDER BY created_at")
            .param("id", alertId).query().listOfRows());
        return out;
    }

    @Transactional
    public void start(UUID alertId, String actor) {
        UUID caseId = openAlertCase(alertId);
        jdbc.sql("UPDATE aml_alerts SET status = 'INVESTIGATING', assigned_to = :a WHERE id = :id AND status = 'OPEN'")
            .param("a", actor).param("id", alertId).update();
        audit.record(caseId, actor, "ALERT_STARTED", Map.of("alertId", alertId));
    }

    @Transactional
    public void addNote(UUID alertId, String actor, String note) {
        if (note == null || note.isBlank() || note.length() > 1000) throw ComplianceException.bad("INVALID_NOTE", "Note must be 1-1000 characters");
        UUID caseId = caseOf(alertId);
        jdbc.sql("INSERT INTO aml_alert_notes (id, alert_id, author, note) VALUES (:id, :a, :u, :n)")
            .param("id", UUID.randomUUID()).param("a", alertId).param("u", actor).param("n", note.trim()).update();
        audit.record(caseId, actor, "ALERT_NOTE_ADDED", Map.of("alertId", alertId));
    }

    @Transactional
    public void escalate(UUID alertId, String actor, String note) {
        UUID caseId = openAlertCase(alertId);
        jdbc.sql("UPDATE aml_alerts SET status = 'ESCALATED' WHERE id = :id").param("id", alertId).update();
        if (note != null && !note.isBlank()) addNote(alertId, actor, note);
        audit.record(caseId, actor, "ALERT_ESCALATED", Map.of("alertId", alertId));
    }

    /**
     * FALSE_POSITIVE = the person is not the listed party; TRUE_MATCH = confirmed (for HIGH_RISK_JURISDICTION alerts:
     * risk confirmed and accepted under enhanced due diligence). Re-runs the case decision afterwards.
     */
    @Transactional
    public void resolve(UUID alertId, String actor, String resolution, String note) {
        String r = resolution == null ? "" : resolution.trim().toUpperCase();
        if (!r.equals("FALSE_POSITIVE") && !r.equals("TRUE_MATCH"))
            throw ComplianceException.bad("INVALID_RESOLUTION", "resolution must be FALSE_POSITIVE or TRUE_MATCH");
        if (note == null || note.trim().length() < 10)
            throw ComplianceException.bad("NOTE_REQUIRED", "Document your reasoning (min 10 characters)");
        UUID caseId = openAlertCase(alertId);
        jdbc.sql("""
            UPDATE aml_alerts SET status = 'RESOLVED', resolution = :r, resolution_note = :n, resolved_by = :a, resolved_at = NOW()
            WHERE id = :id""").param("r", r).param("n", note.trim()).param("a", actor).param("id", alertId).update();
        jdbc.sql("UPDATE aml_matches SET disposition = :r WHERE alert_id = :id").param("r", r).param("id", alertId).update();
        audit.record(caseId, actor, "ALERT_RESOLVED", Map.of("alertId", alertId, "resolution", r));
        decisions.recompute(caseId, actor);
    }

    private UUID caseOf(UUID alertId) {
        return jdbc.sql("SELECT case_id FROM aml_alerts WHERE id = :id").param("id", alertId).query(UUID.class).optional()
            .orElseThrow(() -> ComplianceException.notFound("Alert"));
    }

    private UUID openAlertCase(UUID alertId) {
        var rows = jdbc.sql("SELECT case_id, status FROM aml_alerts WHERE id = :id").param("id", alertId).query().listOfRows();
        if (rows.isEmpty()) throw ComplianceException.notFound("Alert");
        if ("RESOLVED".equals(rows.get(0).get("status"))) throw ComplianceException.conflict("ALREADY_RESOLVED", "Alert is already resolved");
        return (UUID) rows.get(0).get("case_id");
    }
}
