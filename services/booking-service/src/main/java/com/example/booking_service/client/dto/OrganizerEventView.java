package com.example.booking_service.client.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * TF-031 — Vue locale consommateur de l'event-service pour les rapports.
 * Ne devient jamais une entité JPA partagée.
 */
public record OrganizerEventView(
        UUID id,
        String title,
        String status,
        int capacity,
        BigDecimal price,
        Instant startsAt) {
}
