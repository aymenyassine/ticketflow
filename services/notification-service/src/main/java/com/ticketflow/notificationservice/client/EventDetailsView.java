package com.ticketflow.notificationservice.client;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record EventDetailsView(
        UUID id,
        String title,
        String venue,
        String city,
        Instant startsAt,
        BigDecimal price,
        List<TierView> tiers) {

    public record TierView(UUID id, String name, BigDecimal price) {}
}
