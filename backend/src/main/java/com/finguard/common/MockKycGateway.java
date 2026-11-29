package com.finguard.common;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import java.time.Instant;
import java.util.UUID;

@Component
@Profile("mockkyc")
public class MockKycGateway implements KycGateway {

    private volatile String forcedState = "KYC_APPROVED";
    private volatile String forcedAml = "CLEARED";

    public void setForcedStatus(String state, String aml) {
        this.forcedState = state;
        this.forcedAml = aml;
    }

    @Override
    public KycSnapshot getSnapshot(UUID userId) {
        return new KycSnapshot(
            userId,
            UUID.nameUUIDFromBytes(("mock-case-" + userId).getBytes()),
            forcedState,
            forcedAml,
            "LOW",
            Instant.now().minusSeconds(60) // Proves KYC happened 1 minute before payment
        );
    }
}