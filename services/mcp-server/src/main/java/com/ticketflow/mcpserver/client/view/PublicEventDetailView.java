package com.ticketflow.mcpserver.client.view;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record PublicEventDetailView(
        UUID id,
        String title,
        String description,
        String venue,
        Instant startsAt,
        Instant endsAt,
        String city,
        UUID categoryId,
        String categoryName,
        BigDecimal price,
        String status,
        long catalogVersion,
        List<TierView> tiers) {

    public record TierView(
            UUID id,
            String name,
            BigDecimal price,
            int maxPerOrder,
            Instant salesStart,
            Instant salesEnd,
            String availability) {
    }
}
