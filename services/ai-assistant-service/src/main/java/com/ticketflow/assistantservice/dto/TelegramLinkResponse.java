package com.ticketflow.assistantservice.dto;

import java.time.Instant;

/**
 * TF-029 — Réponse de POST /api/v1/assistant/telegram/link.
 */
public record TelegramLinkResponse(
        String code,
        Instant expiresAt
) {}
