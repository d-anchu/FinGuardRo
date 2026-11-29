package com.finguard.common;

import java.util.UUID;

public interface KycGateway {
    KycSnapshot getSnapshot(UUID userId);

    default KycSnapshot requireApproved(UUID userId) {
        KycSnapshot snapshot = getSnapshot(userId);
        if (!snapshot.approved()) {
            throw new KycRequiredException(snapshot.state());
        }
        return snapshot;
    }
}