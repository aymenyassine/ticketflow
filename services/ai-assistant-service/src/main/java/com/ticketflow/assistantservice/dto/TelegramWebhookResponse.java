package com.ticketflow.assistantservice.dto;

/**
 * TF-029 — Réponse retournée par le webhook Telegram.
 */
public record TelegramWebhookResponse(
        String chatId,
        String reply,
        boolean linked,
        boolean toolUsed,
        String toolName
) {}
