package com.ticketflow.mcpserver.security;

import java.util.Set;

/**
 * Delegated customer identity resolved exclusively from a verified JWT principal.
 * Never exposes the raw bearer token in toString().
 */
public record DelegatedIdentity(
        String subject,
        String authorizedParty,
        Set<String> roles,
        Set<String> scopes,
        String bearerToken) {

    @Override
    public String toString() {
        return "DelegatedIdentity[subject=" + subject
                + ", authorizedParty=" + authorizedParty
                + ", roles=" + roles
                + ", scopes=" + scopes
                + ", bearerToken=[REDACTED]]";
    }
}
