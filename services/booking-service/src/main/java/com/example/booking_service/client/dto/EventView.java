package com.example.booking_service.client.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record EventView(UUID id, String title, Instant startsAt, BigDecimal price, int capacity,
        String status, List<TierView> tiers) {

    public EventView {
        tiers = tiers == null ? List.of() : List.copyOf(tiers);
    }

    public EventView(UUID id, String title, Instant startsAt, BigDecimal price, int capacity, String status) {
        this(id, title, startsAt, price, capacity, status, List.of());
    }

    public record TierView(UUID id, String name, BigDecimal price, Integer capacity, int maxPerOrder,
            Instant salesStart, Instant salesEnd) {}
}
