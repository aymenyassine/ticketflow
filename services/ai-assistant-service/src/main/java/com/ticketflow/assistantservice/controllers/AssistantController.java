package com.ticketflow.assistantservice.controllers;

import com.ticketflow.assistantservice.dto.AssistantRequest;
import com.ticketflow.assistantservice.dto.AssistantResponse;
import com.ticketflow.assistantservice.dto.TelegramLinkResponse;
import com.ticketflow.assistantservice.dto.TelegramUpdate;
import com.ticketflow.assistantservice.dto.TelegramWebhookResponse;
import com.ticketflow.assistantservice.service.AssistantService;
import com.ticketflow.assistantservice.service.TelegramLinkService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Optional;
import java.util.UUID;

/**
 * TF-029 — Endpoints du dialogue assistant et intégration Telegram.
 *
 * <p>POST   /api/v1/assistant/chat              → envoyer un message
 * <p>DELETE /api/v1/assistant/sessions/{id}     → purger le contexte
 * <p>POST   /api/v1/assistant/telegram/link     → générer un code de liaison Telegram
 * <p>POST   /api/v1/assistant/telegram/webhook  → recevoir les updates Telegram
 */
@RestController
@RequestMapping("/api/v1/assistant")
public class AssistantController {

    private static final String TELEGRAM_SESSION_PREFIX = "telegram:";
    private static final String IDENTITY_REQUIRED_MSG = "Identity required for personal data";
    private static final String LINK_PROMPT_REPLY =
            "Pour accéder à vos données personnelles, veuillez d'abord lier votre compte TicketFlow avec /link <code>.";

    private final AssistantService assistantService;
    private final TelegramLinkService telegramLinkService;
    private final String telegramWebhookSecret;

    public AssistantController(
            AssistantService assistantService,
            TelegramLinkService telegramLinkService,
            @Value("${ticketflow.assistant.telegram.webhook-secret:}") String telegramWebhookSecret) {
        this.assistantService = assistantService;
        this.telegramLinkService = telegramLinkService;
        this.telegramWebhookSecret = telegramWebhookSecret;
    }

    /**
     * Envoie un message à l'assistant et obtient une réponse.
     * Le LLM peut suggérer un outil ; c'est l'application qui décide de l'appeler.
     */
    @PostMapping("/chat")
    public AssistantResponse chat(
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(value = "X-Correlation-Id", required = false) String correlationIdHeader,
            @Valid @RequestBody AssistantRequest request) {

        String ownerSubject = jwt.getSubject();
        String bearerToken  = "Bearer " + jwt.getTokenValue();
        UUID correlationId  = parseCorrelationId(correlationIdHeader);

        return assistantService.chat(request, ownerSubject, bearerToken, correlationId);
    }

    /**
     * Purge le contexte de la session à la demande de l'utilisateur.
     * La session reste ouverte mais son historique est effacé.
     */
    @DeleteMapping("/sessions/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetSession(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String sessionId) {
        assistantService.resetSession(sessionId, jwt.getSubject());
    }

    /**
     * Génère un code de liaison temporaire à usage unique pour associer un chat Telegram.
     */
    @PostMapping("/telegram/link")
    public TelegramLinkResponse createTelegramLink(@AuthenticationPrincipal Jwt jwt) {
        String bearerToken = "Bearer " + jwt.getTokenValue();
        TelegramLinkService.LinkCodeResult result =
                telegramLinkService.generateLinkCode(jwt.getSubject(), bearerToken);
        return new TelegramLinkResponse(result.code(), result.expiresAt());
    }

    /**
     * Webhook Telegram validé par X-Telegram-Bot-Api-Secret-Token.
     */
    @PostMapping("/telegram/webhook")
    public ResponseEntity<TelegramWebhookResponse> telegramWebhook(
            @RequestHeader(value = "X-Telegram-Bot-Api-Secret-Token", required = false) String secretToken,
            @RequestHeader(value = "X-Correlation-Id", required = false) String correlationIdHeader,
            @RequestBody(required = false) TelegramUpdate update) {

        if (!isValidWebhookSecret(secretToken)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        if (update == null || update.message() == null || update.message().chat() == null
                || update.message().chat().id() == null || update.message().text() == null
                || update.message().text().isBlank()) {
            return ResponseEntity.ok(new TelegramWebhookResponse(null, "", false, false, null));
        }

        String chatId = String.valueOf(update.message().chat().id());
        String text = update.message().text().trim();
        String sessionId = TELEGRAM_SESSION_PREFIX + chatId;

        if (text.startsWith("/link ") || text.startsWith("/start ")) {
            String code = text.substring(text.indexOf(' ') + 1).trim();
            Optional<TelegramLinkService.LinkedAccount> linked = telegramLinkService.completeLink(code, chatId);
            if (linked.isPresent()) {
                assistantService.evictSession(sessionId);
                return ResponseEntity.ok(new TelegramWebhookResponse(
                        chatId,
                        "Votre compte TicketFlow est maintenant lié à cette conversation Telegram.",
                        true,
                        false,
                        null));
            }
            return ResponseEntity.ok(new TelegramWebhookResponse(
                    chatId,
                    "Code de liaison invalide ou expiré. Veuillez générer un nouveau code depuis votre espace TicketFlow.",
                    false,
                    false,
                    null));
        }

        Optional<TelegramLinkService.LinkedAccount> linkedAccount = telegramLinkService.getLinkedAccount(chatId);
        boolean isLinked = linkedAccount.isPresent();
        String ownerSubject = isLinked ? linkedAccount.get().ownerSubject() : sessionId;
        String bearerToken = isLinked ? linkedAccount.get().bearerToken() : null;

        if ("/reset".equalsIgnoreCase(text)) {
            assistantService.resetSession(sessionId, ownerSubject);
            return ResponseEntity.ok(new TelegramWebhookResponse(
                    chatId,
                    "Contexte de conversation réinitialisé.",
                    isLinked,
                    false,
                    null));
        }

        UUID correlationId = parseCorrelationId(correlationIdHeader);
        AssistantResponse response = assistantService.chat(
                new AssistantRequest(text, sessionId),
                ownerSubject,
                bearerToken,
                correlationId);

        String reply = response.reply();
        if (!isLinked && !response.toolUsed() && IDENTITY_REQUIRED_MSG.equals(reply)) {
            reply = LINK_PROMPT_REPLY;
        }

        return ResponseEntity.ok(new TelegramWebhookResponse(
                chatId,
                reply,
                isLinked,
                response.toolUsed(),
                response.toolName()));
    }

    private boolean isValidWebhookSecret(String providedSecret) {
        if (telegramWebhookSecret == null || telegramWebhookSecret.isBlank() || providedSecret == null) {
            return false;
        }
        return MessageDigest.isEqual(
                telegramWebhookSecret.getBytes(StandardCharsets.UTF_8),
                providedSecret.getBytes(StandardCharsets.UTF_8));
    }

    private static UUID parseCorrelationId(String header) {
        if (header == null || header.isBlank()) return UUID.randomUUID();
        try {
            return UUID.fromString(header.trim());
        } catch (IllegalArgumentException ex) {
            return UUID.randomUUID();
        }
    }
}
