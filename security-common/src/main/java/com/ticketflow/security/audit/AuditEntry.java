package com.ticketflow.security.audit;

import java.time.Instant;

/**
 * Immutable business audit record for privileged/admin actions.
 * Contains only non-sensitive metadata: actor, action, resource, timestamp, correlationId, outcome.
 */
public record AuditEntry(
        String actor,
        String action,
        String resource,
        Instant timestamp,
        String correlationId,
        String outcome) {
}
