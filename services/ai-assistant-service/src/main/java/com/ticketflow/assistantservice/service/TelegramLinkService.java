package com.ticketflow.assistantservice.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * TF-029 — Service de liaison temporaire entre un chat Telegram et un compte TicketFlow.
 *
 * <p>Stocke en mémoire uniquement (jamais persisté, jamais loggé) :
 * <ul>
 *   <li>Des codes de liaison à usage unique et durée de vie courte (TTL).</li>
 *   <li>L'association {@code telegramChatId <-> ownerSubject + delegatedBearerToken}.</li>
 * </ul>
 */
@Service
public class TelegramLinkService {

    private static final Logger log = LoggerFactory.getLogger(TelegramLinkService.class);
    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_LENGTH = 8;

    private final SecureRandom secureRandom = new SecureRandom();
    private final long linkTtlSeconds;

    private final Map<String, PendingLink> pendingLinks = new ConcurrentHashMap<>();
    private final Map<String, LinkedAccount> linkedAccounts = new ConcurrentHashMap<>();

    public TelegramLinkService(
            @Value("${ticketflow.assistant.telegram.link-ttl-seconds:300}") long linkTtlSeconds) {
        this.linkTtlSeconds = linkTtlSeconds;
    }

    /**
     * Génère un code de liaison à usage unique pour l'utilisateur authentifié.
     * Le code et le token ne sont jamais loggés.
     */
    public LinkCodeResult generateLinkCode(String ownerSubject, String bearerToken) {
        if (ownerSubject == null || ownerSubject.isBlank()) {
            throw new IllegalArgumentException("ownerSubject must not be blank");
        }
        String code = randomCode();
        Instant expiresAt = Instant.now().plusSeconds(linkTtlSeconds);
        pendingLinks.put(code, new PendingLink(ownerSubject, bearerToken, expiresAt));
        log.info("Generated Telegram link code for subject={}", ownerSubject);
        return new LinkCodeResult(code, expiresAt);
    }

    /**
     * Consomme un code de liaison à usage unique et associe le chat Telegram au compte.
     */
    public Optional<LinkedAccount> completeLink(String code, String telegramChatId) {
        if (code == null || code.isBlank() || telegramChatId == null || telegramChatId.isBlank()) {
            return Optional.empty();
        }
        PendingLink pending = pendingLinks.remove(code.trim().toUpperCase(Locale.ROOT));
        if (pending == null || pending.isExpired()) {
            return Optional.empty();
        }
        LinkedAccount linked = new LinkedAccount(pending.ownerSubject(), pending.bearerToken(), Instant.now());
        linkedAccounts.put(telegramChatId, linked);
        log.info("Linked Telegram chatId={} to subject={}", telegramChatId, pending.ownerSubject());
        return Optional.of(linked);
    }

    public Optional<LinkedAccount> getLinkedAccount(String telegramChatId) {
        if (telegramChatId == null || telegramChatId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(linkedAccounts.get(telegramChatId));
    }

    public void unlink(String telegramChatId) {
        if (telegramChatId != null && !telegramChatId.isBlank()) {
            linkedAccounts.remove(telegramChatId);
        }
    }

    @Scheduled(fixedDelayString = "${ticketflow.assistant.telegram.cleanup-ms:60000}")
    public void evictExpiredPendingLinks() {
        pendingLinks.entrySet().removeIf(entry -> entry.getValue().isExpired());
    }

    private String randomCode() {
        StringBuilder sb = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            sb.append(CODE_ALPHABET.charAt(secureRandom.nextInt(CODE_ALPHABET.length())));
        }
        return sb.toString();
    }

    private record PendingLink(String ownerSubject, String bearerToken, Instant expiresAt) {
        boolean isExpired() {
            return Instant.now().isAfter(expiresAt);
        }
    }

    public record LinkCodeResult(String code, Instant expiresAt) {}

    public record LinkedAccount(String ownerSubject, String bearerToken, Instant linkedAt) {}
}
