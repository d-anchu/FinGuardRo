package com.finguard.compliance.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.finguard.compliance.core.CrossDocumentVerifier;
import com.finguard.compliance.core.KycBundleResult;
import com.finguard.compliance.infra.AuditLog;
import com.finguard.compliance.infra.EncryptedDocumentStorage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.multipart.MultipartFile;

import java.util.*;

@RestController
@RequestMapping("/api/kyc")
public class KycBundleController {

    private final CrossDocumentVerifier verifier;
    private final EncryptedDocumentStorage storage;
    private final JdbcClient jdbc;
    private final AuditLog auditLog;
    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate = new RestTemplate();

    @Value("${finguard.ocr.bundle-url:http://localhost:8001/kyc/verify-bundle}")
    private String bundleServiceUrl;

    public KycBundleController(
            CrossDocumentVerifier verifier,
            EncryptedDocumentStorage storage,
            JdbcClient jdbc,
            AuditLog auditLog,
            ObjectMapper objectMapper
    ) {
        this.verifier = verifier;
        this.storage = storage;
        this.jdbc = jdbc;
        this.auditLog = auditLog;
        this.objectMapper = objectMapper;
    }

    @PostMapping(value = "/verify-bundle", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @SuppressWarnings("unchecked")
    public ResponseEntity<KycBundleResult> verifyBundle(
            @RequestParam("userId") String userId,
            @RequestPart(value = "aadhaar", required = false) MultipartFile aadhaar,
            @RequestPart(value = "pan", required = false) MultipartFile pan,
            @RequestPart(value = "drivingLicense", required = false) MultipartFile drivingLicense,
            @RequestPart("selfie") MultipartFile selfie
    ) throws Exception {

        // Any 1-3 documents are accepted. Keep slot info so each result is checked against its slot.
        List<MultipartFile> documents = new java.util.ArrayList<>();
        List<String> expectedFamilies = new java.util.ArrayList<>();
        List<String> slotLabels = new java.util.ArrayList<>();
        if (aadhaar != null && !aadhaar.isEmpty()) { documents.add(aadhaar); expectedFamilies.add("Aadhaar"); slotLabels.add("Aadhaar"); }
        if (pan != null && !pan.isEmpty()) { documents.add(pan); expectedFamilies.add("Pan_Card"); slotLabels.add("PAN"); }
        if (drivingLicense != null && !drivingLicense.isEmpty()) { documents.add(drivingLicense); expectedFamilies.add("Driving_License"); slotLabels.add("Driving License"); }

        if (documents.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Upload at least one document (Aadhaar, PAN or Driving License).");
        }

        for (MultipartFile doc : documents) {
            storage.store(doc.getBytes());
        }
        storage.store(selfie.getBytes());

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();

        for (MultipartFile doc : documents) {
            byte[] bytes = doc.getBytes();
            String name = doc.getOriginalFilename() != null ? doc.getOriginalFilename() : "doc.jpg";
            body.add("documents", new ByteArrayResource(bytes) {
                @Override public String getFilename() { return name; }
            });
        }
        byte[] selfieBytes = selfie.getBytes();
        body.add("selfie", new ByteArrayResource(selfieBytes) {
            @Override public String getFilename() { return "selfie.jpg"; }
        });

        ResponseEntity<Map> cvResponse;
        try {
            cvResponse = restTemplate.postForEntity(
                    bundleServiceUrl, new HttpEntity<>(body, headers), Map.class
            );
        } catch (HttpStatusCodeException e) {
            // OCR service answered with 4xx/5xx (e.g. 422 "No clear face detected in selfie")
            String detail = e.getResponseBodyAsString();
            throw new ResponseStatusException(
                    e.getStatusCode().is4xxClientError() ? HttpStatus.UNPROCESSABLE_ENTITY : HttpStatus.BAD_GATEWAY,
                    "OCR service rejected the request: " + detail, e);
        } catch (ResourceAccessException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "OCR service unreachable at " + bundleServiceUrl, e);
        }

        Map<String, Object> responseBody = cvResponse.getBody();
        List<Map<String, Object>> docs = responseBody == null
                ? List.of()
                : (List<Map<String, Object>>) responseBody.get("documents");
        if (docs == null || docs.size() != documents.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "OCR service returned an unexpected response");
        }

        Map<String, Map<String, String>> mergedFields = new HashMap<>();
        Map<String, Double> faceScores = new HashMap<>();

        for (int i = 0; i < docs.size(); i++) {
            Map<String, Object> d = docs.get(i);
            String family = (String) d.get("model_family");
            String classifiedAs = (String) d.get("classified_as");

            // Wrong document in the wrong slot (e.g. PAN uploaded under Aadhaar)
            if (!expectedFamilies.get(i).equals(family)) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "The file uploaded as " + slotLabels.get(i) + " looks like '" + classifiedAs
                                + "'. Please upload the correct document.");
            }

            mergedFields.putIfAbsent(family, new HashMap<>());
            Map<String, Map<String, Object>> fields = (Map<String, Map<String, Object>>) d.get("fields");
            if (fields != null) {
                fields.forEach((k, v) -> mergedFields.get(family).put(k, (String) v.get("text")));
            }

            if (d.get("face_similarity") != null) {
                faceScores.put(family, ((Number) d.get("face_similarity")).doubleValue());
            }
        }

        KycBundleResult result = verifier.verify(mergedFields, faceScores);
        persistBundleResult(userId, result);
        return ResponseEntity.ok(result);
    }

    private void persistBundleResult(String userId, KycBundleResult result) {
        UUID uid;
        try {
            uid = UUID.fromString(userId);
        } catch (IllegalArgumentException e) {
            uid = UUID.nameUUIDFromBytes(userId.getBytes());
        }

        String state = switch (result.decision()) {
            case "AUTO_APPROVED" -> "APPROVED";
            case "MANUAL_REVIEW" -> "UNDER_REVIEW";
            default -> "REJECTED";
        };
        String riskLevel = result.riskScore() >= 65 ? "HIGH" : (result.riskScore() >= 30 ? "MEDIUM" : "LOW");
        String reasonJson;
        try {
            reasonJson = objectMapper.writeValueAsString(Map.of(
                    "decision", result.decision(),
                    "reasonCodes", result.reasonCodes(),
                    "nameConsistent", result.nameConsistent(),
                    "dobConsistent", result.dobConsistent(),
                    "addressConsistent", result.addressConsistent(),
                    "allFacesMatched", result.allFacesMatched(),
                    "faceSimilarityByDoc", result.faceSimilarityByDoc()
            ));
        } catch (Exception e) {
            reasonJson = String.join(",", result.reasonCodes());
        }

        UUID caseId = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO kyc_cases (id, user_id, state, risk_level, kyc_risk_score, overall_risk_score, decision, decision_reason, submitted_at)
                VALUES (:id, :uid, :state, :riskLevel, :score, :score, :decision, :reason, NOW())
                """)
                .param("id", caseId)
                .param("uid", uid)
                .param("state", state)
                .param("riskLevel", riskLevel)
                .param("score", result.riskScore())
                .param("decision", result.decision())
                .param("reason", reasonJson)
                .update();

        auditLog.record(caseId, "system:triangulated-kyc", "BUNDLE_VERIFIED", Map.of(
                "decision", result.decision(),
                "riskScore", result.riskScore(),
                "reasonCodes", result.reasonCodes()
        ));
    }
}
