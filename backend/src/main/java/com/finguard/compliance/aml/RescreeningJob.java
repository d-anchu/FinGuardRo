package com.finguard.compliance.aml;

import com.finguard.compliance.infra.ComplianceService;
import com.finguard.compliance.kyc.KycDecisionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.List;
import java.util.UUID;

/**
 * Ongoing monitoring: watchlists change after onboarding, so approved customers are screened again.
 * A new hit flips aml_status to REVIEW, which makes KycSnapshot.approved() false and stops payments immediately.
 */
@ComplianceService
public class RescreeningJob {

    private static final Logger log = LoggerFactory.getLogger(RescreeningJob.class);

    private final JdbcClient jdbc;
    private final ScreeningService screening;
    private final KycDecisionService decisions;

    public RescreeningJob(JdbcClient jdbc, ScreeningService screening, KycDecisionService decisions) {
        this.jdbc = jdbc; this.screening = screening; this.decisions = decisions;
    }

    @Scheduled(cron = "${finguard.compliance.rescreen-cron:0 0 2 * * *}")
    public void scheduled() { rescreenApproved(); }

    /** Also callable after a watchlist import. Returns the number of customers with new alerts. */
    public int rescreenApproved() {
        List<UUID> ids = jdbc.sql("SELECT id FROM kyc_cases WHERE state = 'KYC_APPROVED' AND aml_status = 'CLEARED'")
            .query(UUID.class).list();
        int flagged = 0;
        for (UUID id : ids) {
            try {
                if (screening.screenCase(id, "RESCREEN").newAlerts() > 0) {
                    decisions.recompute(id, "SYSTEM");
                    flagged++;
                }
            } catch (Exception e) {
                log.error("Re-screening failed for case {}", id, e);
            }
        }
        log.info("Re-screened {} approved customers, {} newly flagged", ids.size(), flagged);
        return flagged;
    }
}
