package com.ticketflow.assistantservice.telegram;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Map;

/** Client minimal et borné de l'API Telegram Bot. */
@Component
public class TelegramBotClient {

    private static final Logger log = LoggerFactory.getLogger(TelegramBotClient.class);
    private final RestClient client;
    private final boolean enabled;
    private final String token;

    public TelegramBotClient(
            @Value("${ticketflow.assistant.telegram.bot-token:}") String token,
            @Value("${ticketflow.assistant.telegram.send-replies:false}") boolean enabled,
            @Value("${ticketflow.assistant.telegram.api-base-url:https://api.telegram.org}") String apiBaseUrl,
            @Value("${ticketflow.assistant.telegram.connect-timeout-ms:2000}") long connectTimeoutMs,
            @Value("${ticketflow.assistant.telegram.read-timeout-ms:5000}") long readTimeoutMs) {
        var factory = new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(connectTimeoutMs));
        factory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        this.token = token == null ? "" : token.trim();
        this.enabled = enabled && !this.token.isBlank();
        this.client = RestClient.builder().baseUrl(apiBaseUrl).requestFactory(factory).build();
    }

    public void sendMessage(String chatId, String text) {
        if (!enabled || chatId == null || chatId.isBlank() || text == null || text.isBlank()) {
            return;
        }
        try {
            client.post()
                    .uri("/bot{token}/sendMessage", token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("chat_id", chatId, "text", text.substring(0, Math.min(text.length(), 4096))))
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception ex) {
            // Telegram indisponible ne doit pas faire échouer le traitement métier.
            log.warn("Telegram reply delivery failed chatId={} errorType={}", chatId, ex.getClass().getSimpleName());
        }
    }
}
