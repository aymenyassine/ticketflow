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
            String text,
            TelegramVoice voice
    ) {
        public TelegramMessage(TelegramChat chat, String text) {
            this(chat, text, null);
        }
    }

    public record TelegramChat(
            Long id
    ) {}

    public record TelegramVoice(
            @JsonProperty("file_id") String fileId,
            Integer duration,
            @JsonProperty("mime_type") String mimeType,
            @JsonProperty("file_size") Long fileSize
    ) {}
}
