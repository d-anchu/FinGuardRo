package com.finguard.compliance.infra;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.Map;
import java.util.UUID;

/** Append-only audit trail (UPDATE/DELETE are blocked by a database trigger). Never put PII in {@code detail}. */
@ComplianceService
public class AuditLog {

    private final JdbcClient jdbc;
    private final ObjectMapper mapper;

    public AuditLog(JdbcClient jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public void record(UUID caseId, String actor, String action, Map<String, ?> detail) {
        String json;
        try { json = mapper.writeValueAsString(detail == null ? Map.of() : detail); }
        catch (JsonProcessingException e) { json = "{}"; }
        jdbc.sql("INSERT INTO kyc_audit_log (case_id, actor, action, detail) VALUES (:c, :a, :x, CAST(:d AS jsonb))")
            .param("c", caseId).param("a", actor).param("x", action).param("d", json).update();
    }
}
