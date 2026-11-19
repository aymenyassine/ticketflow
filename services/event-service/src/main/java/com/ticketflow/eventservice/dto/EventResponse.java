package com.ticketflow.eventservice.dto;

import com.ticketflow.eventservice.entities.Event;
import com.ticketflow.eventservice.entities.EventStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import java.util.List;
import com.ticketflow.eventservice.entities.TicketTier;

public record EventResponse(UUID id, String title, String description, String venue,
        Instant startsAt, BigDecimal price, int capacity, EventStatus status, Instant createdAt,
        UUID venueId, String city, UUID categoryId, String category, Instant endsAt, List<Tier> tiers) {
    public static EventResponse from(Event event) {
        return from(event, event.activeTiers());
    }

    public static EventResponse from(Event event, List<TicketTier> tiers) {
        return new EventResponse(event.getId(), event.getTitle(), event.getDescription(), event.getVenue(),
                event.getStartsAt(), event.getPrice(), event.getCapacity(), event.getStatus(), event.getCreatedAt(),
                event.getCatalogueVenue() == null ? null : event.getCatalogueVenue().getId(),
                event.getCatalogueVenue() == null ? null : event.getCatalogueVenue().getCity(),
                event.getCategory() == null ? null : event.getCategory().getId(),
                event.getCategory() == null ? null : event.getCategory().getName(), event.getEndsAt(),
                tiers.stream().map(Tier::from).toList());
    }
    public record Tier(UUID id, String name, BigDecimal price, int capacity, int maxPerOrder,
            Instant salesStart, Instant salesEnd) {
        static Tier from(TicketTier tier) {
            return new Tier(tier.getId(), tier.getName(), tier.getPrice(), tier.getCapacity(),
                    tier.getMaxPerOrder(), tier.getSalesStart(), tier.getSalesEnd());
        }
    }
}
