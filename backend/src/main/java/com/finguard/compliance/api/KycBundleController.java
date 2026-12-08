package com.finguard.compliance.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.finguard.compliance.ai.GroqComplianceService;
import com.finguard.compliance.ai.GroqComplianceService.DocumentPayload;
import com.finguard.compliance.ai.GroqComplianceService.FullComplianceEvaluation;
import com.finguard.compliance.infra.AuditLog;
import com.finguard.compliance.infra.EncryptedDocumentStorage;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.*;

@RestController
@RequestMapping("/api/kyc")
public class KycBundleController {

    private final GroqComplianceService geminiService;
    private final EncryptedDocumentStorage storage;
    private final JdbcClient jdbc;
    private final AuditLog auditLog;
    private final ObjectMapper objectMapper;

    public KycBundleController(
            GroqComplianceService geminiService,
            EncryptedDocumentStorage storage,
            JdbcClient jdbc,
            AuditLog auditLog,
            ObjectMapper objectMapper
    ) {
        this.geminiService = geminiService;
        this.storage = storage;
        this.jdbc = jdbc;
        this.auditLog = auditLog;
        this.objectMapper = objectMapper;
    }

    @PostMapping(value = "/verify-bundle", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<FullComplianceEvaluation> verifyBundle(
            @RequestParam(value = "userId", defaultValue = "11111111-1111-1111-1111-111111111111") String userId,
            @RequestParam(value = "apiKey", required = false) String apiKeyParam,
            @RequestHeader(value = "X-Groq-Api-Key", required = false) String apiKeyHeader,
            @RequestPart(value = "documents", required = false) List<MultipartFile> documents,
            @RequestPart(value = "transactionLogs", required = false) List<MultipartFile> transactionLogs
    ) throws Exception {
        List<DocumentPayload> kycPayloads = toPayloads(documents);
        List<DocumentPayload> txPayloads = toPayloads(transactionLogs);

        if (kycPayloads.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Please upload at least one KYC document.");
        }

        // Encrypt & store uploaded files at rest
        for (DocumentPayload doc : kycPayloads) {
            storage.store(doc.bytes());
        }
        for (DocumentPayload tx : txPayloads) {
            storage.store(tx.bytes());
        }

        String apiKey = (apiKeyHeader != null && !apiKeyHeader.isBlank()) ? apiKeyHeader : apiKeyParam;
        FullComplianceEvaluation result = geminiService.evaluate(userId, kycPayloads, txPayloads, apiKey);

        persistApprovedCase(userId, result);
        return ResponseEntity.ok(result);
    }

    private List<DocumentPayload> toPayloads(List<MultipartFile> files) throws Exception {
        if (files == null || files.isEmpty()) return List.of();
        List<DocumentPayload> list = new ArrayList<>();
        for (MultipartFile f : files) {
            if (f != null && !f.isEmpty()) {
                String name = f.getOriginalFilename() != null ? f.getOriginalFilename() : "document.jpg";
                String mime = f.getContentType() != null ? f.getContentType() : "image/jpeg";
                list.add(new DocumentPayload(name, mime, f.getBytes()));
            }
        }
        return list;
    }

    private void persistApprovedCase(String userId, FullComplianceEvaluation result) {
        UUID uid;
        try {
            uid = UUID.fromString(userId);
        } catch (IllegalArgumentException e) {
            uid = UUID.nameUUIDFromBytes(userId.getBytes(StandardCharsets.UTF_8));
        }

        String riskLevel = result.complianceSummary().riskScore().toUpperCase(Locale.ROOT);
        if (!riskLevel.equals("LOW") && !riskLevel.equals("MEDIUM") && !riskLevel.equals("HIGH")) {
            riskLevel = "LOW";
        }
        int numericRisk = switch (riskLevel) {
            case "HIGH" -> 70;
            case "MEDIUM" -> 35;
            default -> 5;
        };

        String fullName = result.kycCompletenessResult().extracted().fullName();
        if (fullName == null || fullName.isBlank()) {
            fullName = "Verified FinGuard Customer";
        }
        String docType = mapDocType(result.kycCompletenessResult().extracted().documentType());
        String docMasked = result.kycCompletenessResult().extracted().documentNumberMasked();

        String reasonText;
        try {
            reasonText = objectMapper.writeValueAsString(Map.of(
                    "engineMode", result.engineMode(),
                    "model", result.modelUsed(),
                    "summary", result.complianceSummary().summary(),
                    "amlRisk", result.amlRiskResult().riskScore(),
                    "amlFlags", result.amlRiskResult().flags()
            ));
        } catch (Exception e) {
            reasonText = result.complianceSummary().summary();
        }
        if (reasonText.length() > 495) {
            reasonText = reasonText.substring(0, 492) + "...";
        }

        Optional<UUID> existingCaseId = jdbc.sql(
                "SELECT id FROM kyc_cases WHERE user_id = :uid AND state <> 'KYC_REJECTED' LIMIT 1"
        ).param("uid", uid).query(UUID.class).optional();

        UUID caseId;
        if (existingCaseId.isPresent()) {
            caseId = existingCaseId.get();
            jdbc.sql("""
                    UPDATE kyc_cases
                    SET state = 'KYC_APPROVED',
                        aml_status = 'CLEARED',
                        risk_level = :riskLevel,
                        full_name = COALESCE(:fullName, full_name),
                        declared_doc_type = COALESCE(:docType, declared_doc_type),
                        declared_doc_number_masked = COALESCE(:docMasked, declared_doc_number_masked),
                        kyc_risk_score = :score,
                        aml_risk_score = :score,
                        overall_risk_score = :score,
                        decision = 'AUTO_APPROVED',
                        decision_reason = :reason,
                        decided_by = 'gemini-compliance-engine',
                        decided_at = NOW(),
                        verified_at = NOW(),
                        updated_at = NOW()
                    WHERE id = :id
                    """)
                    .param("riskLevel", riskLevel)
                    .param("fullName", fullName)
                    .param("docType", docType)
                    .param("docMasked", docMasked)
                    .param("score", numericRisk)
                    .param("reason", reasonText)
                    .param("id", caseId)
                    .update();
        } else {
            caseId = UUID.randomUUID();
            jdbc.sql("""
                    INSERT INTO kyc_cases (
                        id, user_id, state, aml_status, risk_level, full_name,
                        declared_doc_type, declared_doc_number_masked,
                        kyc_risk_score, aml_risk_score, overall_risk_score,
                        decision, decision_reason, decided_by, decided_at, verified_at, submitted_at
                    )
                    VALUES (
                        :id, :uid, 'KYC_APPROVED', 'CLEARED', :riskLevel, :fullName,
                        :docType, :docMasked,
                        :score, :score, :score,
                        'AUTO_APPROVED', :reason, 'gemini-compliance-engine', NOW(), NOW(), NOW()
                    )
                    """)
                    .param("id", caseId)
                    .param("uid", uid)
                    .param("riskLevel", riskLevel)
                    .param("fullName", fullName)
                    .param("docType", docType)
                    .param("docMasked", docMasked)
                    .param("score", numericRisk)
                    .param("reason", reasonText)
                    .update();
        }

        auditLog.record(caseId, "system:gemini-kyc-aml", "GEMINI_COMPLIANCE_APPROVED", Map.of(
                "engineMode", result.engineMode(),
                "amlRisk", result.amlRiskResult().riskScore(),
                "decision", result.decision()
        ));
    }

    private static String mapDocType(String raw) {
        if (raw == null) return "PAN";
        String upper = raw.toUpperCase(Locale.ROOT);
        if (upper.contains("AADHAAR") || upper.contains("AADHAR")) return "AADHAAR";
        if (upper.contains("PASSPORT")) return "PASSPORT";
        if (upper.contains("DRIV")) return "DRIVING_LICENCE";
        if (upper.contains("VOTER")) return "VOTER_ID";
        return "PAN";
    }
}
