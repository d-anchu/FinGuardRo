package com.finguard.compliance.infra;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;

import java.util.UUID;

public final class Actors {
    private Actors() {}

    /** The authenticated principal name is the user's UUID (Supabase `sub` claim later; demo header today). */
    public static UUID userId(Authentication auth) {
        try { return UUID.fromString(auth.getName()); }
        catch (RuntimeException e) { throw new ComplianceException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Invalid user identity"); }
    }

    public static String actor(Authentication auth) {
        String n = auth.getName();
        return n.length() <= 64 ? n : n.substring(0, 64);
    }
}
