package com.finguard.common;

import java.time.Instant;
import java.util.UUID;

public record KycSnapshot(
    UUID userId,
    UUID caseId,
    String state,
    String amlStatus,
    String riskLevel,
    Instant verifiedAt
) {
    public boolean approved() {
        return "KYC_APPROVED".equals(state) && "CLEARED".equals(amlStatus);
    }
}