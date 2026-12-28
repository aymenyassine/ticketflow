package com.ticketflow.assistantservice.model;

import java.time.Instant;
import java.util.UUID;

/**
 * TF-029 — Enregistrement d'audit d'un appel MCP tool.
 *
 * <p>Ne stocke jamais le prompt complet, les tokens ni les données de paiement.
 * Contient uniquement : tool, acteur, décision, durée, correlationId.
 */
public record ToolInvocationAudit(
        UUID correlationId,
        String toolName,
        String actorSubject,
        boolean allowed,
        String decisionReason,
        long durationMs,
        Instant recordedAt) {

    public static ToolInvocationAudit allowed(
            UUID correlationId, String toolName, String actorSubject, long durationMs) {
        return new ToolInvocationAudit(
                correlationId, toolName, actorSubject,
                true, "tool in allowlist", durationMs, Instant.now());
    }

    public static ToolInvocationAudit denied(
            UUID correlationId, String toolName, String actorSubject, String reason) {
        return new ToolInvocationAudit(
                correlationId, toolName, actorSubject,
                false, reason, 0L, Instant.now());
    }
}
