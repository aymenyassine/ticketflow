package com.ticketflow.assistantservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * TF-029 — Corps de la requête POST /api/v1/assistant/chat.
 */
public record AssistantRequest(

        @NotBlank
        @Size(max = 1000)
        String message,

        /** Identifiant de session (créé côté client, UUID recommandé). Null = nouvelle session. */
        String sessionId
) {}
