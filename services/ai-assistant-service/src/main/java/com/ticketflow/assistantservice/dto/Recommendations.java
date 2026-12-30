package com.ticketflow.assistantservice.dto;

import java.util.List;
import java.util.UUID;

/** Sortie structurée du modèle et réponse de POST /api/v1/assistant/recommendations. */
public record Recommendations(List<Pick> picks) {

    public record Pick(UUID eventId, String title, String reason) {}
}
