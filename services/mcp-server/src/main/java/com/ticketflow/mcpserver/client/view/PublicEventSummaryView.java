package com.ticketflow.mcpserver.client.view;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PublicEventSummaryView(
        UUID id,
        String title,
        Instant startsAt,
        Instant endsAt,
        String city,
        UUID categoryId,
        String categoryName,
        BigDecimal startingPrice,
        String availability,
        long catalogVersion) {
}
