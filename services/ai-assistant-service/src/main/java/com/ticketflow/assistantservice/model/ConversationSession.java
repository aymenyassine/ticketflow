package com.ticketflow.assistantservice.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * TF-029 — Contexte de conversation avec TTL.
 *
 * <p>Chaque session appartient à un seul propriétaire (ownerSubject).
 * Elle expire après {@code ttlSeconds} secondes d'inactivité et peut être
 * purgée explicitement. Le contenu sensible (tokens, données de paiement)
 * n'est jamais stocké.
 */
public final class ConversationSession {

    private final String sessionId;
    private final String ownerSubject;
    private final long ttlSeconds;

    private volatile Instant expiresAt;
    private volatile boolean reset = false;

    /** Messages de la conversation (rôle + contenu non sensible). */
    private final List<ConversationTurn> turns = new ArrayList<>();

    public ConversationSession(String sessionId, String ownerSubject, long ttlSeconds) {
        this.sessionId    = sessionId;
        this.ownerSubject = ownerSubject;
        this.ttlSeconds   = ttlSeconds;
        this.expiresAt    = Instant.now().plusSeconds(ttlSeconds);
    }

    // -------------------------------------------------------------------------

    public String getSessionId()    { return sessionId; }
    public String getOwnerSubject() { return ownerSubject; }
    public Instant getExpiresAt()   { return expiresAt; }
    public boolean isReset()        { return reset; }

    public boolean isExpired() {
        return Instant.now().isAfter(expiresAt);
    }

    /** Renouvelle le TTL à chaque interaction. */
    public synchronized void touch() {
        expiresAt = Instant.now().plusSeconds(ttlSeconds);
        reset = false;
    }

    /** Purge le contexte (demande utilisateur ou expiration). */
    public synchronized void purge() {
        turns.clear();
        reset = true;
        // On ne réinitialise pas expiresAt — la session reste ouverte mais vide.
    }

    public synchronized void addTurn(ConversationTurn turn) {
        turns.add(turn);
        touch();
    }

    public synchronized List<ConversationTurn> getTurns() {
        return Collections.unmodifiableList(turns);
    }

    public record ConversationTurn(String role, String content, Instant recordedAt) {
        public static ConversationTurn user(String content) {
            return new ConversationTurn("user", content, Instant.now());
        }
        public static ConversationTurn assistant(String content) {
            return new ConversationTurn("assistant", content, Instant.now());
        }
    }
}
