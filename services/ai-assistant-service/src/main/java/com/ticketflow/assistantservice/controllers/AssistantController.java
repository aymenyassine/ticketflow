package com.ticketflow.assistantservice.controllers;

import com.ticketflow.assistantservice.dto.AssistantRequest;
import com.ticketflow.assistantservice.dto.AssistantResponse;
import com.ticketflow.assistantservice.dto.RecommendationRequest;
import com.ticketflow.assistantservice.dto.Recommendations;
import com.ticketflow.assistantservice.dto.TelegramLinkResponse;
import com.ticketflow.assistantservice.dto.TelegramUpdate;
import com.ticketflow.assistantservice.dto.TelegramWebhookResponse;
import com.ticketflow.assistantservice.service.AssistantService;
import com.ticketflow.assistantservice.service.RateLimiter;
import com.ticketflow.assistantservice.service.TelegramLinkService;
import com.ticketflow.assistantservice.telegram.TelegramBotClient;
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
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * TF-029 — Endpoints du dialogue assistant et intégration Telegram.
 *
 * <p>POST   /api/v1/assistant/chat              → envoyer un message
 * <p>POST   /api/v1/assistant/recommendations   → recommandations structurées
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
    private final RateLimiter rateLimiter;
    private final int maxRequestLength;
    private final String telegramWebhookSecret;
    private final TelegramBotClient telegramBotClient;
    private final int maxVoiceDurationSeconds;
    private final long maxVoiceBytes;
    private final ConcurrentHashMap<Long, Long> processedUpdates = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, RateWindow> webhookRate = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, RateWindow> linkGenerationRate = new ConcurrentHashMap<>();
    private static final int MAX_WEBHOOK_BYTES = 64 * 1024;
    private static final int MAX_MESSAGE_LENGTH = 4096;
    private static final int MAX_REQUESTS_PER_WINDOW = 30;
    private static final int MAX_LINK_CODES_PER_WINDOW = 5;
    private static final long RATE_WINDOW_MS = 60_000L;

    public AssistantController(
            AssistantService assistantService,
            TelegramLinkService telegramLinkService,
            TelegramBotClient telegramBotClient,
            RateLimiter rateLimiter,
            @Value("${ticketflow.assistant.max-message-length:1000}") int maxRequestLength,
            @Value("${ticketflow.assistant.telegram.webhook-secret:}") String telegramWebhookSecret,
            @Value("${ticketflow.assistant.telegram.max-voice-duration-seconds:60}") int maxVoiceDurationSeconds,
            @Value("${ticketflow.assistant.telegram.max-voice-bytes:2097152}") long maxVoiceBytes) {
        this.assistantService = assistantService;
        this.telegramLinkService = telegramLinkService;
        this.telegramBotClient = telegramBotClient;
        this.rateLimiter = rateLimiter;
        this.maxRequestLength = maxRequestLength;
        this.telegramWebhookSecret = telegramWebhookSecret;
        this.maxVoiceDurationSeconds = maxVoiceDurationSeconds;
        this.maxVoiceBytes = maxVoiceBytes;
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

        requireModelCallAllowed(request.message(), jwt);
        String ownerSubject = jwt.getSubject();
        String bearerToken  = "Bearer " + jwt.getTokenValue();
        UUID correlationId  = parseCorrelationId(correlationIdHeader);

        return assistantService.chat(request, ownerSubject, bearerToken, correlationId);
    }

    /** Recommande des événements publiés à partir d'une demande en texte libre. */
    @PostMapping("/recommendations")
    public Recommendations recommendations(
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(value = "X-Correlation-Id", required = false) String correlationIdHeader,
            @Valid @RequestBody RecommendationRequest request) {

        requireModelCallAllowed(request.message(), jwt);
        return assistantService.recommend(request.message(), jwt.getSubject(),
                "Bearer " + jwt.getTokenValue(), parseCorrelationId(correlationIdHeader));
    }

    /** Longueur d'abord (400), puis quota par utilisateur (429), avant tout appel au modèle. */
    private void requireModelCallAllowed(String message, Jwt jwt) {
        if (message.length() > maxRequestLength) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Le message dépasse " + maxRequestLength + " caractères");
        }
        if (!rateLimiter.tryAcquire(jwt.getSubject())) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Trop de demandes. Réessayez dans une minute.");
        }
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
        if (!allowedLinkGeneration(jwt.getSubject())) {
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.TOO_MANY_REQUESTS, "Too many Telegram link code requests");
        }
        String bearerToken = "Bearer " + jwt.getTokenValue();
        TelegramLinkService.LinkCodeResult result =
                telegramLinkService.generateLinkCode(jwt.getSubject(), bearerToken);
        return new TelegramLinkResponse(result.code(), result.expiresAt());
    }

    @DeleteMapping("/telegram/link")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeTelegramLink(@AuthenticationPrincipal Jwt jwt) {
        telegramLinkService.revokeByOwner(jwt.getSubject());
        assistantService.evictSessionsForOwner(jwt.getSubject());
    }

    /**
     * Webhook Telegram validé par X-Telegram-Bot-Api-Secret-Token.
     */
    @PostMapping("/telegram/webhook")
    public ResponseEntity<TelegramWebhookResponse> telegramWebhook(
            @RequestHeader(value = "X-Telegram-Bot-Api-Secret-Token", required = false) String secretToken,
            @RequestHeader(value = "X-Correlation-Id", required = false) String correlationIdHeader,
            @RequestHeader(value = "Content-Length", required = false) Long contentLength,
            @RequestBody(required = false) TelegramUpdate update) {

        if (!isValidWebhookSecret(secretToken)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        if (contentLength != null && contentLength > MAX_WEBHOOK_BYTES) {
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).build();
        }

        if (update == null || update.message() == null || update.message().chat() == null
                || update.updateId() == null || update.updateId() < 0
                || update.message().chat().id() == null) {
            return ResponseEntity.ok(new TelegramWebhookResponse(null, "", false, false, null));
        }

        String rawText = update.message().text();
        TelegramUpdate.TelegramVoice voice = update.message().voice();
        boolean hasText = rawText != null && !rawText.isBlank() && rawText.length() <= MAX_MESSAGE_LENGTH;
        boolean hasVoice = voice != null && voice.fileId() != null && !voice.fileId().isBlank();

        if (!hasText && !hasVoice) {
            return ResponseEntity.ok(new TelegramWebhookResponse(null, "", false, false, null));
        }

        String chatId = String.valueOf(update.message().chat().id());
        if (!allowedByRateLimit(chatId)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
        }
        if (processedUpdates.putIfAbsent(update.updateId(), System.currentTimeMillis()) != null) {
            return ResponseEntity.ok(new TelegramWebhookResponse(chatId, "", false, false, null));
        }

        String sessionId = TELEGRAM_SESSION_PREFIX + chatId;

        if (hasText) {
            String text = rawText.trim();
            if (text.startsWith("/link ") || text.startsWith("/start ")) {
                String code = text.substring(text.indexOf(' ') + 1).trim();
                Optional<TelegramLinkService.LinkedAccount> linked = telegramLinkService.completeLink(code, chatId);
                if (linked.isPresent()) {
                    assistantService.evictSession(sessionId);
                    TelegramWebhookResponse response = new TelegramWebhookResponse(
                            chatId,
                            "Votre compte TicketFlow est maintenant lié à cette conversation Telegram.",
                            true,
                            false,
                            null);
                    telegramBotClient.sendMessage(chatId, response.reply());
                    return ResponseEntity.ok(response);
                }
                TelegramWebhookResponse response = new TelegramWebhookResponse(
                        chatId,
                        "Code de liaison invalide ou expiré. Veuillez générer un nouveau code depuis votre espace TicketFlow.",
                        false,
                        false,
                        null);
                telegramBotClient.sendMessage(chatId, response.reply());
                return ResponseEntity.ok(response);
            }
        }

        Optional<TelegramLinkService.LinkedAccount> linkedAccount = telegramLinkService.getLinkedAccount(chatId);
        boolean isLinked = linkedAccount.isPresent();
        String ownerSubject = isLinked ? linkedAccount.get().ownerSubject() : sessionId;
        String bearerToken = isLinked ? linkedAccount.get().bearerToken() : null;

        if (hasText && "/reset".equalsIgnoreCase(rawText.trim())) {
            assistantService.resetSession(sessionId, ownerSubject);
            TelegramWebhookResponse response = new TelegramWebhookResponse(
                    chatId,
                    "Contexte de conversation réinitialisé.",
                    isLinked,
                    false,
                    null);
            telegramBotClient.sendMessage(chatId, response.reply());
            return ResponseEntity.ok(response);
        }

        UUID correlationId = parseCorrelationId(correlationIdHeader);
        AssistantResponse response;

        if (!hasText && hasVoice) {
            if ((voice.duration() != null && voice.duration() > maxVoiceDurationSeconds)
                    || (voice.fileSize() != null && voice.fileSize() > maxVoiceBytes)) {
                String limitMsg = String.format(
                        "Le message vocal dépasse la limite autorisée (%ds / %d Mo max).",
                        maxVoiceDurationSeconds,
                        Math.max(1L, maxVoiceBytes / (1024L * 1024L)));
                TelegramWebhookResponse limitResponse = new TelegramWebhookResponse(
                        chatId, limitMsg, isLinked, false, null);
                telegramBotClient.sendMessage(chatId, limitResponse.reply());
                return ResponseEntity.ok(limitResponse);
            }

            Optional<byte[]> audioBytes = telegramBotClient.downloadVoice(voice.fileId(), maxVoiceBytes);
            if (audioBytes.isEmpty()) {
                TelegramWebhookResponse downloadErr = new TelegramWebhookResponse(
                        chatId,
                        "Impossible de récupérer le message vocal. Veuillez réessayer ou envoyer un message texte.",
                        isLinked,
                        false,
                        null);
                telegramBotClient.sendMessage(chatId, downloadErr.reply());
                return ResponseEntity.ok(downloadErr);
            }

            response = assistantService.chatAudio(
                    audioBytes.get(), voice.mimeType(), sessionId, ownerSubject, bearerToken, correlationId);
        } else {
            response = assistantService.chat(
                    new AssistantRequest(rawText.trim(), sessionId),
                    ownerSubject,
                    bearerToken,
                    correlationId);
        }

        String reply = response.reply();
        if (!isLinked && !response.toolUsed() && IDENTITY_REQUIRED_MSG.equals(reply)) {
            reply = LINK_PROMPT_REPLY;
        }

        TelegramWebhookResponse webhookResponse = new TelegramWebhookResponse(
                chatId,
                reply,
                isLinked,
                response.toolUsed(),
                response.toolName());
        telegramBotClient.sendMessage(chatId, webhookResponse.reply());
        return ResponseEntity.ok(webhookResponse);
    }

    private boolean isValidWebhookSecret(String providedSecret) {
        if (telegramWebhookSecret == null || telegramWebhookSecret.isBlank() || providedSecret == null) {
            return false;
        }
        return MessageDigest.isEqual(
                telegramWebhookSecret.getBytes(StandardCharsets.UTF_8),
                providedSecret.getBytes(StandardCharsets.UTF_8));
    }

    private boolean allowedByRateLimit(String chatId) {
        long now = System.currentTimeMillis();
        RateWindow current = webhookRate.compute(chatId, (key, previous) -> {
            if (previous == null || now - previous.startedAt() >= RATE_WINDOW_MS) {
                return new RateWindow(now, 1);
            }
            return new RateWindow(previous.startedAt(), previous.count() + 1);
        });
        return current.count() <= MAX_REQUESTS_PER_WINDOW;
    }

    private boolean allowedLinkGeneration(String ownerSubject) {
        long now = System.currentTimeMillis();
        RateWindow current = linkGenerationRate.compute(ownerSubject, (key, previous) -> {
            if (previous == null || now - previous.startedAt() >= RATE_WINDOW_MS) {
                return new RateWindow(now, 1);
            }
            return new RateWindow(previous.startedAt(), previous.count() + 1);
        });
        return current.count() <= MAX_LINK_CODES_PER_WINDOW;
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 300_000L)
    void purgeWebhookState() {
        long cutoff = System.currentTimeMillis() - RATE_WINDOW_MS * 2;
        processedUpdates.entrySet().removeIf(entry -> entry.getValue() < cutoff);
        webhookRate.entrySet().removeIf(entry -> entry.getValue().startedAt() < cutoff);
        linkGenerationRate.entrySet().removeIf(entry -> entry.getValue().startedAt() < cutoff);
    }

    private static UUID parseCorrelationId(String header) {
        if (header == null || header.isBlank()) return UUID.randomUUID();
        try {
            return UUID.fromString(header.trim());
        } catch (IllegalArgumentException ex) {
            return UUID.randomUUID();
        }
    }

    private record RateWindow(long startedAt, int count) {}
}
