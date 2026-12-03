package com.finguard.compliance.kyc;

import java.util.UUID;

/** Published inside the submit transaction; the pipeline reacts after commit. */
public record KycSubmittedEvent(UUID caseId) {}
