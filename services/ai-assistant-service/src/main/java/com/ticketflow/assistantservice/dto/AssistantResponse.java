package com.ticketflow.assistantservice.dto;

import java.time.Instant;

/**
 * TF-029 — Réponse du POST /api/v1/assistant/chat.
 */
public record AssistantResponse(
        String sessionId,
        String reply,
        boolean toolUsed,
        String toolName,
        Instant generatedAt
) {
    public static AssistantResponse of(
            String sessionId, String reply, boolean toolUsed, String toolName) {
        return new AssistantResponse(sessionId, reply, toolUsed, toolName, Instant.now());
    }
}
