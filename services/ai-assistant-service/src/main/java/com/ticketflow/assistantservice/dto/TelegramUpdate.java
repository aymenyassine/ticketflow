package com.ticketflow.assistantservice.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * TF-029 — Payload entrant du webhook Telegram.
 */
public record TelegramUpdate(
        @JsonProperty("update_id") Long updateId,
        TelegramMessage message
) {
    public record TelegramMessage(
            TelegramChat chat,
            String text
    ) {}

    public record TelegramChat(
            Long id
    ) {}
}
