package com.ticketflow.assistantservice.model;

import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * TF-029 — Store en mémoire des sessions TTL.
 *
 * <p>Stockage in-process : pas de base de données, pas de tokens ni de données
 * de paiement. Un job périodique purge les sessions expirées. Toute session purgée
 * ou supprimée voit aussi sa conversation effacée de la {@link ChatMemory}.
 */
@Component
public class ConversationSessionStore {

    private final long ttlSeconds;
    private final ChatMemory chatMemory;
    private final Map<String, ConversationSession> sessions = new ConcurrentHashMap<>();

    public ConversationSessionStore(
            @Value("${ticketflow.assistant.session.ttl-seconds:600}") long ttlSeconds,
            ChatMemory chatMemory) {
        this.ttlSeconds = ttlSeconds;
        this.chatMemory = chatMemory;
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
                    purge(existing);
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
            purge(session);
        }
    }

    /**
     * Supprime une session (ex: transition d'une session Telegram anonyme vers un compte lié).
     */
    public void evict(String sessionId) {
        if (sessionId != null && !sessionId.isBlank()) {
            sessions.computeIfPresent(sessionId, (id, session) -> forget(session));
        }
    }

    public void evictForOwner(String ownerSubject) {
        if (ownerSubject == null || ownerSubject.isBlank()) {
            return;
        }
        removeWhere(session -> ownerSubject.equals(session.getOwnerSubject()));
    }

    /** Suppression périodique des sessions expirées. */
    @Scheduled(fixedDelayString = "${ticketflow.assistant.session.cleanup-ms:60000}")
    public void evictExpired() {
        removeWhere(ConversationSession::isExpired);
    }

    private void removeWhere(Predicate<ConversationSession> condition) {
        sessions.keySet().forEach(id -> sessions.computeIfPresent(id,
                (key, session) -> condition.test(session) ? forget(session) : session));
    }

    private void purge(ConversationSession session) {
        chatMemory.clear(session.conversationId());
        session.markReset();
    }

    /** Efface la conversation et renvoie null pour retirer la session de la map. */
    private ConversationSession forget(ConversationSession session) {
        chatMemory.clear(session.conversationId());
        return null;
    }
}
