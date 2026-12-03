package com.finguard.compliance.kyc;

import com.finguard.common.KycGateway;
import com.finguard.common.KycSnapshot;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * The real KycGateway used by PaymentService (replaces MockKycGateway outside the 'mockkyc' profile).
 * A customer may pay only when KycSnapshot.approved(): state = KYC_APPROVED and amlStatus = CLEARED.
 * Because AML re-screening can flip amlStatus to REVIEW/BLOCKED at any time, an already-approved customer
 * is stopped on the very next payment attempt.
 */
@Component
@Profile("!mockkyc")
public class DbKycGateway implements KycGateway {

    private final CaseRepository cases;

    public DbKycGateway(CaseRepository cases) { this.cases = cases; }

    @Override
    public KycSnapshot getSnapshot(UUID userId) {
        return cases.latestForUser(userId)
            .map(c -> new KycSnapshot(userId, c.id(), c.state(), c.amlStatus(), c.riskLevel(), c.verifiedAt()))
            .orElseGet(() -> new KycSnapshot(userId, null, "KYC_NOT_STARTED", "PENDING", "LOW", null));
    }
}
