package com.finguard.compliance.core;

/** Identity documents the engine can verify. */
public enum DocType {
    PASSPORT(true), AADHAAR(false), PAN(false), DRIVING_LICENCE(true), VOTER_ID(false);

    private final boolean hasExpiry;

    DocType(boolean hasExpiry) { this.hasExpiry = hasExpiry; }

    public boolean hasExpiry() { return hasExpiry; }
}
