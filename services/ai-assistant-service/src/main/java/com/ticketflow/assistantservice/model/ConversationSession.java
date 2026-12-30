package com.ticketflow.assistantservice.model;

import java.time.Instant;

/**
 * TF-029 — Contexte de conversation avec TTL.
 *
 * <p>Chaque session appartient à un seul propriétaire (ownerSubject).
 * Elle expire après {@code ttlSeconds} secondes d'inactivité et peut être
 * purgée explicitement. Les messages sont dans la {@code ChatMemory} de Spring AI,
 * sous {@link #conversationId()}.
 */
public final class ConversationSession {

    private final String sessionId;
    private final String ownerSubject;
    private final long ttlSeconds;

    private volatile Instant expiresAt;
    private volatile boolean reset = false;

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

    /** Clé de mémoire propre à l'utilisateur et à la session. */
    public String conversationId() {
        return ownerSubject + "|" + sessionId;
    }

    public boolean isExpired() {
        return Instant.now().isAfter(expiresAt);
    }

    /** Renouvelle le TTL à chaque interaction. */
    public synchronized void touch() {
        expiresAt = Instant.now().plusSeconds(ttlSeconds);
        reset = false;
    }

    /** Signale la purge du contexte. La session reste ouverte mais vide : expiresAt ne change pas. */
    synchronized void markReset() {
        reset = true;
    }
}
