package com.ticketflow.assistantservice.model;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * TF-029 — Store en mémoire des sessions TTL.
 *
 * <p>Stockage in-process : pas de base de données, pas de tokens ni de données
 * de paiement. Un job périodique purge les sessions expirées.
 */
@Component
public class ConversationSessionStore {

    private final long ttlSeconds;
    private final Map<String, ConversationSession> sessions = new ConcurrentHashMap<>();

    public ConversationSessionStore(
            @Value("${ticketflow.assistant.session.ttl-seconds:600}") long ttlSeconds) {
        this.ttlSeconds = ttlSeconds;
    }

    /**
     * Récupère ou crée une session pour le propriétaire donné.
     * Si la session existante est expirée elle est purgée et recréée.
     */
    public ConversationSession getOrCreate(String sessionId, String ownerSubject) {
        if (sessionId != null && !sessionId.isBlank()) {
            ConversationSession existing = sessions.get(sessionId);
            if (existing != null) {
                if (existing.isExpired()) {
                    existing.purge();
                }
                if (!existing.getOwnerSubject().equals(ownerSubject)) {
                    // Sécurité : la session appartient à un autre utilisateur
                    throw new IllegalArgumentException("Session does not belong to the requesting user");
                }
                return existing;
            }
        }
        String id = (sessionId != null && !sessionId.isBlank())
                ? sessionId
                : UUID.randomUUID().toString();
        ConversationSession session = new ConversationSession(id, ownerSubject, ttlSeconds);
        sessions.put(id, session);
        return session;
    }

    /**
     * Purge explicite demandée par l'utilisateur.
     * Ne supprime pas la session — la garde ouverte mais vide.
     */
    public void reset(String sessionId, String ownerSubject) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        ConversationSession session = sessions.get(sessionId);
        if (session != null && session.getOwnerSubject().equals(ownerSubject)) {
            session.purge();
        }
    }

    /**
     * Supprime une session (ex: transition d'une session Telegram anonyme vers un compte lié).
     */
    public void evict(String sessionId) {
        if (sessionId != null && !sessionId.isBlank()) {
            sessions.remove(sessionId);
        }
    }

    public void evictForOwner(String ownerSubject) {
        if (ownerSubject == null || ownerSubject.isBlank()) {
            return;
        }
        sessions.entrySet().removeIf(entry -> ownerSubject.equals(entry.getValue().getOwnerSubject()));
    }

    /** Suppression périodique des sessions expirées. */
    @Scheduled(fixedDelayString = "${ticketflow.assistant.session.cleanup-ms:60000}")
    public void evictExpired() {
        sessions.entrySet().removeIf(e -> e.getValue().isExpired());
    }
}
