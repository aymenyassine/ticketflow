package com.ticketflow.assistantservice.ai;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Ce que les outils ont réellement fait pendant un appel au modèle. Un objet par requête. */
public class ToolTrace {

    private final Map<UUID, String> upcomingEvents = new LinkedHashMap<>();
    private String lastTool;
    private boolean identityRequired;
    private boolean failed;

    synchronized void succeeded(String toolName) {
        lastTool = toolName;
    }

    synchronized void failed() {
        failed = true;
    }

    synchronized void identityRequired() {
        identityRequired = true;
    }

    synchronized void upcomingEvent(UUID id, String title) {
        upcomingEvents.put(id, title);
    }

    /** Dernier outil exécuté avec succès, ou null. */
    public synchronized String lastTool() {
        return lastTool;
    }

    public synchronized boolean hasFailed() {
        return failed;
    }

    /** Vrai si un outil personnel a été refusé faute de jeton délégué. */
    public synchronized boolean isIdentityRequired() {
        return identityRequired;
    }

    /** Événements publiés et à venir renvoyés par le catalogue : identifiant et titre réels. */
    public synchronized Map<UUID, String> upcomingEvents() {
        return Map.copyOf(upcomingEvents);
    }
}
