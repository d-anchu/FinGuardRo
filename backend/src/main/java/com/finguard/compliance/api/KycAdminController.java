package com.finguard.compliance.api;

import com.finguard.compliance.core.DocumentVerifier.Verification;
import com.finguard.compliance.infra.Actors;
import com.finguard.compliance.infra.ComplianceRestController;
import com.finguard.compliance.kyc.KycReviewService;
import com.finguard.compliance.kyc.KycReviewService.Correction;
import com.finguard.compliance.kyc.KycReviewService.DocContent;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Back-office KYC review. Whole /api/admin/** tree requires ROLE_ADMIN (SecurityConfig). */
@ComplianceRestController
@RequestMapping("/api/admin/kyc")
public class KycAdminController {

    public record RejectRequest(String reason) {}
    public record DecisionRequest(String decision, String note) {}

    private final KycReviewService review;

    public KycAdminController(KycReviewService review) { this.review = review; }

    @GetMapping("/cases")
    public List<Map<String, Object>> cases(@RequestParam(required = false) String state) {
        return review.listCases(state);
    }

    @GetMapping("/cases/{id}")
    public Map<String, Object> caseDetail(@PathVariable UUID id) {
        return review.caseDetail(id);
    }

    /** Streams the decrypted document to the reviewer. Audited; never cached; never sniffed. */
    @GetMapping("/documents/{id}/content")
    public ResponseEntity<byte[]> content(Authentication auth, @PathVariable UUID id) {
        DocContent d = review.readDocument(id, Actors.actor(auth));
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(d.contentType()))
            .cacheControl(CacheControl.noStore())
            .header("X-Content-Type-Options", "nosniff")
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename("document").build().toString())
            .body(d.bytes());
    }

    @PutMapping("/documents/{id}/ocr")
    public Verification correct(Authentication auth, @PathVariable UUID id, @RequestBody Correction body) {
        return review.correctOcr(id, Actors.actor(auth), body);
    }

    @PostMapping("/documents/{id}/verify")
    public Map<String, String> verify(Authentication auth, @PathVariable UUID id) {
        review.verifyDocument(id, Actors.actor(auth));
        return Map.of("status", "VERIFIED");
    }

    @PostMapping("/documents/{id}/reject")
    public Map<String, String> reject(Authentication auth, @PathVariable UUID id, @RequestBody RejectRequest body) {
        review.rejectDocument(id, Actors.actor(auth), body.reason());
        return Map.of("status", "REJECTED");
    }

    @PostMapping("/cases/{id}/decision")
    public Map<String, Object> decide(Authentication auth, @PathVariable UUID id, @RequestBody DecisionRequest body) {
        return review.decide(id, Actors.actor(auth), body.decision(), body.note());
    }
}
