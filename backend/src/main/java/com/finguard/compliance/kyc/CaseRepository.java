package com.finguard.compliance.kyc;

import com.finguard.compliance.core.DocType;
import com.finguard.compliance.infra.ComplianceException;
import com.finguard.compliance.infra.ComplianceService;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

@ComplianceService
public class CaseRepository {

    private static final String COLS = """
        id, user_id, state, aml_status, risk_level, full_name, date_of_birth, nationality, residence_country,
        address_line, city, postal_code, declared_doc_type, declared_doc_number_masked, declared_doc_number_hmac,
        kyc_risk_score, aml_risk_score, overall_risk_score, decision, decision_reason, verified_at, submitted_at""";

    static final RowMapper<CaseRow> MAPPER = (rs, i) -> new CaseRow(
        rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
        rs.getString("state"), rs.getString("aml_status"), rs.getString("risk_level"),
        rs.getString("full_name"), rs.getObject("date_of_birth", LocalDate.class),
        trim(rs.getString("nationality")), trim(rs.getString("residence_country")),
        rs.getString("address_line"), rs.getString("city"), rs.getString("postal_code"),
        rs.getString("declared_doc_type") == null ? null : DocType.valueOf(rs.getString("declared_doc_type")),
        rs.getString("declared_doc_number_masked"), trim(rs.getString("declared_doc_number_hmac")),
        rs.getInt("kyc_risk_score"), rs.getInt("aml_risk_score"), rs.getInt("overall_risk_score"),
        rs.getString("decision"), rs.getString("decision_reason"),
        instant(rs, "verified_at"), instant(rs, "submitted_at"));

    private final JdbcClient jdbc;

    public CaseRepository(JdbcClient jdbc) { this.jdbc = jdbc; }

    public Optional<CaseRow> latestForUser(UUID userId) {
        return jdbc.sql("SELECT " + COLS + " FROM kyc_cases WHERE user_id = :u ORDER BY created_at DESC LIMIT 1")
            .param("u", userId).query(MAPPER).optional();
    }

    public Optional<CaseRow> find(UUID id) {
        return jdbc.sql("SELECT " + COLS + " FROM kyc_cases WHERE id = :id").param("id", id).query(MAPPER).optional();
    }

    public CaseRow require(UUID id) {
        return find(id).orElseThrow(() -> ComplianceException.notFound("KYC case"));
    }

    /** Row lock: serialises concurrent decisions on the same case. Call inside a transaction. */
    public CaseRow requireForUpdate(UUID id) {
        return jdbc.sql("SELECT " + COLS + " FROM kyc_cases WHERE id = :id FOR UPDATE").param("id", id)
            .query(MAPPER).optional().orElseThrow(() -> ComplianceException.notFound("KYC case"));
    }

    private static String trim(String s) { return s == null ? null : s.trim(); }

    static Instant instant(ResultSet rs, String col) throws SQLException {
        OffsetDateTime t = rs.getObject(col, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }
}
