package com.finguard.compliance.kyc;

import com.finguard.compliance.aml.ScreeningService;
import com.finguard.compliance.infra.AuditLog;
import com.finguard.compliance.infra.ComplianceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** After submit: OCR every new document -> AML screening -> combined decision. Runs off the request thread. */
@ComplianceService
public class KycPipeline {

    private static final Logger log = LoggerFactory.getLogger(KycPipeline.class);

    private final JdbcClient jdbc;
    private final DocumentOcrService ocr;
    private final ScreeningService screening;
    private final KycDecisionService decision;
    private final AuditLog audit;

    public KycPipeline(JdbcClient jdbc, DocumentOcrService ocr, ScreeningService screening,
                       KycDecisionService decision, AuditLog audit) {
        this.jdbc = jdbc; this.ocr = ocr; this.screening = screening; this.decision = decision; this.audit = audit;
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSubmitted(KycSubmittedEvent event) {
        run(event.caseId());
    }

    public void run(UUID caseId) {
        try {
            // compare-and-set: only one worker may take a SUBMITTED case
            int taken = jdbc.sql("UPDATE kyc_cases SET state = 'PROCESSING', updated_at = NOW() WHERE id = :id AND state = 'SUBMITTED'")
                .param("id", caseId).update();
            if (taken == 0) return;

            List<UUID> docs = jdbc.sql("SELECT id FROM kyc_documents WHERE case_id = :c AND status = 'PENDING' ORDER BY uploaded_at")
                .param("c", caseId).query(UUID.class).list();
            for (UUID docId : docs) {
                try {
                    ocr.process(docId);
                } catch (Exception e) {                                  // never lose a document: hand it to a reviewer
                    log.error("Document {} failed processing", docId, e);
                    jdbc.sql("""
                        UPDATE kyc_documents SET status = 'PROCESSING', needs_review = TRUE,
                            status_reason = 'Processing error - needs manual review' WHERE id = :id""")
                        .param("id", docId).update();
                }
            }
            screening.screenCase(caseId, "ONBOARDING");
            decision.recompute(caseId, "SYSTEM");
        } catch (Exception e) {
            log.error("KYC pipeline failed for case {}", caseId, e);
            jdbc.sql("UPDATE kyc_cases SET state = 'MANUAL_REVIEW', decision_reason = 'Pipeline error - manual review', updated_at = NOW() WHERE id = :id AND state IN ('SUBMITTED','PROCESSING')")
                .param("id", caseId).update();
            audit.record(caseId, "SYSTEM", "PIPELINE_ERROR", Map.of("error", e.getClass().getSimpleName()));
        }
    }

    /** Crash recovery: pick up cases that were submitted but never processed. */
    @Scheduled(fixedDelay = 60_000, initialDelay = 30_000)
    public void recoverStuck() {
        jdbc.sql("UPDATE kyc_cases SET state = 'SUBMITTED' WHERE state = 'PROCESSING' AND updated_at < NOW() - INTERVAL '10 minutes'").update();
        List<UUID> ids = jdbc.sql("SELECT id FROM kyc_cases WHERE state = 'SUBMITTED' AND updated_at < NOW() - INTERVAL '2 minutes'")
            .query(UUID.class).list();
        ids.forEach(this::run);
    }
}
