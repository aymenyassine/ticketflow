package com.ticketflow.assistantservice.dto;

import jakarta.validation.constraints.NotBlank;

/** Envies de l'utilisateur, en texte libre. La longueur est contrôlée par configuration. */
public record RecommendationRequest(@NotBlank String message) {}
