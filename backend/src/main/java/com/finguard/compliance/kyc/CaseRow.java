package com.finguard.compliance.kyc;

import com.finguard.compliance.core.DocType;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Snapshot of one kyc_cases row. */
public record CaseRow(
    UUID id, UUID userId, String state, String amlStatus, String riskLevel,
    String fullName, LocalDate dateOfBirth, String nationality, String residenceCountry,
    String addressLine, String city, String postalCode,
    DocType declaredDocType, String declaredDocNumberMasked, String declaredDocNumberHmac,
    int kycRiskScore, int amlRiskScore, int overallRiskScore,
    String decision, String decisionReason, Instant verifiedAt, Instant submittedAt) {

    public boolean terminal() { return "KYC_APPROVED".equals(state) || "KYC_REJECTED".equals(state); }
}
