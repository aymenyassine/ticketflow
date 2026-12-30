package com.ticketflow.assistantservice.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * TF-029 — Corps de la requête POST /api/v1/assistant/chat.
 */
public record AssistantRequest(

        /** Longueur maximale : {@code ticketflow.assistant.max-message-length}. */
        @NotBlank
        String message,

        /** Identifiant de session (créé côté client, UUID recommandé). Null = nouvelle session. */
        String sessionId
) {}
