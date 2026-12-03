package com.finguard.compliance.aml;

import com.finguard.compliance.core.ListType;
import com.finguard.compliance.core.RiskScorer.Jurisdiction;
import com.finguard.compliance.core.WatchlistMatcher;
import com.finguard.compliance.core.WatchlistMatcher.Match;
import com.finguard.compliance.infra.AuditLog;
import com.finguard.compliance.infra.ComplianceService;
import com.finguard.compliance.kyc.CaseRepository;
import com.finguard.compliance.kyc.CaseRow;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Sanctions, PEP and adverse-media screening plus jurisdiction risk.
 * Every hit becomes an AML alert that an analyst must resolve. A (case, watchlist entry) pair is raised only once,
 * so a hit already reviewed as a false positive is never re-raised by re-screening.
 */
@ComplianceService
public class ScreeningService {

    public record Result(int matches, int newAlerts) {}

    private final JdbcClient jdbc;
    private final CaseRepository cases;
    private final WatchlistService watchlist;
    private final AuditLog audit;

    @Value("${finguard.compliance.aml-potential-threshold:0.85}") private double potential;
    @Value("${finguard.compliance.aml-strong-threshold:0.93}") private double strong;
    @Value("${finguard.compliance.high-risk-countries:KP,IR,MM}") private Set<String> highRisk;
    @Value("${finguard.compliance.elevated-countries:}") private Set<String> elevated;

    public ScreeningService(JdbcClient jdbc, CaseRepository cases, WatchlistService watchlist, AuditLog audit) {
        this.jdbc = jdbc; this.cases = cases; this.watchlist = watchlist; this.audit = audit;
    }

    public Jurisdiction jurisdiction(CaseRow c) {
        Jurisdiction j = Jurisdiction.NORMAL;
        for (String cc : new String[]{c.nationality(), c.residenceCountry()}) {
            if (cc == null) continue;
            if (highRisk.contains(cc)) return Jurisdiction.HIGH;
            if (elevated.contains(cc)) j = Jurisdiction.ELEVATED;
        }
        return j;
    }

    @Transactional
    public Result screenCase(UUID caseId, String trigger) {
        CaseRow c = cases.require(caseId);

        Set<String> names = new LinkedHashSet<>();
        if (c.fullName() != null) names.add(c.fullName());
        names.addAll(jdbc.sql("""
            SELECT DISTINCT o.full_name FROM kyc_ocr_results o JOIN kyc_documents d ON d.id = o.document_id
            WHERE d.case_id = :c AND o.full_name IS NOT NULL""").param("c", caseId).query(String.class).list());

        Map<UUID, Match> best = new LinkedHashMap<>();                    // best hit per watchlist entry
        for (String name : names) {
            for (Match m : WatchlistMatcher.screen(new WatchlistMatcher.Subject(name, c.dateOfBirth()),
                    watchlist.active(), potential, strong)) {
                best.merge(m.entry().id(), m, (a, b) -> a.score() >= b.score() ? a : b);
            }
        }

        UUID screeningId = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO aml_screenings (id, case_id, trigger_type, screened_names, status, match_count)
            VALUES (:id, :c, :t, :n, :s, :m)""")
            .param("id", screeningId).param("c", caseId).param("t", trigger).param("n", String.join(", ", names))
            .param("s", best.isEmpty() ? "CLEAR" : "POTENTIAL_MATCH").param("m", best.size()).update();

        int created = 0;
        for (Match m : best.values()) {
            boolean seen = jdbc.sql("SELECT COUNT(*) FROM aml_matches WHERE case_id = :c AND entry_id = :e")
                .param("c", caseId).param("e", m.entry().id()).query(Long.class).single() > 0;
            if (seen) continue;
            UUID alertId = UUID.randomUUID();
            jdbc.sql("""
                INSERT INTO aml_alerts (id, case_id, alert_type, severity, summary)
                VALUES (:id, :c, :t, :sev, :sum)""")
                .param("id", alertId).param("c", caseId).param("t", m.entry().type().name())
                .param("sev", severity(m)).param("sum", summary(m)).update();
            jdbc.sql("""
                INSERT INTO aml_matches (id, screening_id, case_id, entry_id, alert_id, list_type, score, matched_name, dob_relation)
                VALUES (:id, :s, :c, :e, :a, :t, :sc, :mn, :dob)""")
                .param("id", UUID.randomUUID()).param("s", screeningId).param("c", caseId).param("e", m.entry().id())
                .param("a", alertId).param("t", m.entry().type().name()).param("sc", m.score())
                .param("mn", m.matchedName()).param("dob", m.dobRelation()).update();
            created++;
        }

        if (jurisdiction(c) == Jurisdiction.HIGH && jdbc.sql(
                "SELECT COUNT(*) FROM aml_alerts WHERE case_id = :c AND alert_type = 'HIGH_RISK_JURISDICTION'")
                .param("c", caseId).query(Long.class).single() == 0) {
            jdbc.sql("""
                INSERT INTO aml_alerts (id, case_id, alert_type, severity, summary)
                VALUES (:id, :c, 'HIGH_RISK_JURISDICTION', 'HIGH', :s)""")
                .param("id", UUID.randomUUID()).param("c", caseId)
                .param("s", "Customer nationality/residence is on the high-risk jurisdiction list: enhanced due diligence required").update();
            created++;
        }

        audit.record(caseId, "SYSTEM", "AML_SCREENED", Map.of("trigger", trigger, "matches", best.size(), "newAlerts", created));
        return new Result(best.size(), created);
    }

    private static String severity(Match m) {
        return switch (m.entry().type()) {
            case SANCTIONS -> m.strong() ? "CRITICAL" : "HIGH";
            case PEP -> m.strong() ? "HIGH" : "MEDIUM";
            case ADVERSE_MEDIA -> m.strong() ? "MEDIUM" : "LOW";
        };
    }

    private static String summary(Match m) {
        String s = String.format(Locale.ROOT, "%s hit: %.0f%% name match with '%s' (source %s, DOB %s)",
            m.entry().type(), m.score() * 100, m.matchedName(), m.entry().source(), m.dobRelation());
        return s.length() <= 500 ? s : s.substring(0, 497) + "...";
    }
}
