package com.ticketflow.assistantservice.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;

/** Persistent and single-use Telegram account-linking service for TF-030. */
@Service
public class TelegramLinkService {
    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_LENGTH = 8;
    private final SecureRandom secureRandom = new SecureRandom();
    private final JdbcTemplate jdbc;
    private final long linkTtlSeconds;
    private final long activeLinkTtlSeconds;

    public TelegramLinkService(JdbcTemplate jdbc,
            @Value("${ticketflow.assistant.telegram.link-ttl-seconds:300}") long linkTtlSeconds,
            @Value("${ticketflow.assistant.telegram.active-link-ttl-seconds:2592000}") long activeLinkTtlSeconds) {
        if (linkTtlSeconds <= 0 || activeLinkTtlSeconds <= 0) {
            throw new IllegalArgumentException("Telegram link TTL values must be positive");
        }
        this.jdbc = jdbc;
        this.linkTtlSeconds = linkTtlSeconds;
        this.activeLinkTtlSeconds = activeLinkTtlSeconds;
    }

    @Transactional
    public LinkCodeResult generateLinkCode(String ownerSubject, String bearerToken) {
        if (ownerSubject == null || ownerSubject.isBlank()) {
            throw new IllegalArgumentException("ownerSubject must not be blank");
        }
        String code = randomCode();
        Instant expiresAt = Instant.now().plusSeconds(linkTtlSeconds);
        jdbc.update("DELETE FROM telegram_links WHERE owner_subject = ? AND status = 'PENDING'", ownerSubject);
        jdbc.update("INSERT INTO telegram_links (code_hash, owner_subject, bearer_token, pending_expires_at, status) "
                        + "VALUES (?, ?, ?, ?, 'PENDING')", hash(code), ownerSubject, bearerToken, expiresAt);
        return new LinkCodeResult(code, expiresAt);
    }

    @Transactional
    public Optional<LinkedAccount> completeLink(String code, String telegramChatId) {
        if (code == null || code.isBlank() || telegramChatId == null || telegramChatId.isBlank()) {
            return Optional.empty();
        }
        String codeHash = hash(code.trim().toUpperCase(Locale.ROOT));
        var rows = jdbc.query("SELECT owner_subject, bearer_token, pending_expires_at FROM telegram_links "
                        + "WHERE code_hash = ? AND status = 'PENDING'",
                (rs, rowNum) -> new PendingRow(rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant()), codeHash);
        if (rows.isEmpty()) return Optional.empty();
        PendingRow pending = rows.getFirst();
        Instant now = Instant.now();
        if (!now.isBefore(pending.expiresAt())) {
            jdbc.update("DELETE FROM telegram_links WHERE code_hash = ?", codeHash);
            return Optional.empty();
        }
        Instant activeExpiresAt = now.plusSeconds(activeLinkTtlSeconds);
        jdbc.update("DELETE FROM telegram_links WHERE telegram_chat_id = ? AND status IN ('REVOKED', 'EXPIRED')",
                telegramChatId);
        jdbc.update("UPDATE telegram_links SET status = 'REVOKED', revoked_at = ? "
                        + "WHERE telegram_chat_id = ? AND status = 'ACTIVE'", now, telegramChatId);
        int updated = jdbc.update("UPDATE telegram_links SET telegram_chat_id = ?, linked_at = ?, "
                        + "active_expires_at = ?, status = 'ACTIVE' WHERE code_hash = ? AND status = 'PENDING'",
                telegramChatId, now, activeExpiresAt, codeHash);
        return updated == 1
                ? Optional.of(new LinkedAccount(pending.ownerSubject(), pending.bearerToken(), now, activeExpiresAt))
                : Optional.empty();
    }

    @Transactional(readOnly = true)
    public Optional<LinkedAccount> getLinkedAccount(String telegramChatId) {
        if (telegramChatId == null || telegramChatId.isBlank()) return Optional.empty();
        var rows = jdbc.query("SELECT owner_subject, bearer_token, linked_at, active_expires_at FROM telegram_links "
                        + "WHERE telegram_chat_id = ? AND status = 'ACTIVE'",
                (rs, rowNum) -> new LinkedAccount(rs.getString(1), rs.getString(2),
                        rs.getTimestamp(3).toInstant(), rs.getTimestamp(4).toInstant()), telegramChatId);
        if (rows.isEmpty()) return Optional.empty();
        LinkedAccount linked = rows.getFirst();
        if (linked.isExpired()) {
            jdbc.update("UPDATE telegram_links SET status = 'EXPIRED', revoked_at = ? "
                            + "WHERE telegram_chat_id = ? AND status = 'ACTIVE'", Instant.now(), telegramChatId);
            return Optional.empty();
        }
        return Optional.of(linked);
    }

    @Transactional
    public void revokeByOwner(String ownerSubject) {
        if (ownerSubject == null || ownerSubject.isBlank()) return;
        jdbc.update("DELETE FROM telegram_links WHERE owner_subject = ? AND status = 'REVOKED'", ownerSubject);
        jdbc.update("UPDATE telegram_links SET status = 'REVOKED', revoked_at = ? "
                        + "WHERE owner_subject = ? AND status IN ('ACTIVE', 'PENDING')", Instant.now(), ownerSubject);
    }

    @Transactional
    public void unlink(String telegramChatId) {
        if (telegramChatId == null || telegramChatId.isBlank()) return;
        jdbc.update("DELETE FROM telegram_links WHERE telegram_chat_id = ? AND status = 'REVOKED'", telegramChatId);
        jdbc.update("UPDATE telegram_links SET status = 'REVOKED', revoked_at = ? "
                        + "WHERE telegram_chat_id = ? AND status = 'ACTIVE'", Instant.now(), telegramChatId);
    }

    @Scheduled(fixedDelayString = "${ticketflow.assistant.telegram.cleanup-ms:60000}")
    @Transactional
    public void evictExpiredLinks() {
        Instant now = Instant.now();
        jdbc.update("DELETE FROM telegram_links WHERE status = 'PENDING' AND pending_expires_at <= ?", now);
        jdbc.update("UPDATE telegram_links SET status = 'EXPIRED', revoked_at = ? "
                        + "WHERE status = 'ACTIVE' AND active_expires_at <= ?", now, now);
    }

    private String randomCode() {
        StringBuilder result = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            result.append(CODE_ALPHABET.charAt(secureRandom.nextInt(CODE_ALPHABET.length())));
        }
        return result.toString();
    }

    private static String hash(String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(code.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    private record PendingRow(String ownerSubject, String bearerToken, Instant expiresAt) {}
    public record LinkCodeResult(String code, Instant expiresAt) {}
    public record LinkedAccount(String ownerSubject, String bearerToken, Instant linkedAt, Instant expiresAt) {
        boolean isExpired() { return Instant.now().isAfter(expiresAt); }
    }
}
