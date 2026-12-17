package com.ticketflow.eventservice.dto;

import com.ticketflow.eventservice.entities.Event;
import com.ticketflow.eventservice.entities.EventStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.ticketflow.eventservice.entities.TicketTier;

public record EventResponse(UUID id, String title, String description, String venue,
        Instant startsAt, BigDecimal price, int capacity, EventStatus status, Instant createdAt,
        UUID venueId, String city, UUID categoryId, String category, Instant endsAt,
        long catalogVersion, List<Tier> tiers) {

    public static EventResponse from(Event event, List<TicketTier> tiers, Map<UUID, Long> reservedPerTier,
            int limitedThreshold) {
        return new EventResponse(event.getId(), event.getTitle(), event.getDescription(), event.getVenue(),
                event.getStartsAt(), event.getPrice(), event.getCapacity(), event.getStatus(), event.getCreatedAt(),
                event.getCatalogueVenue() == null ? null : event.getCatalogueVenue().getId(),
                event.getCatalogueVenue() == null ? null : event.getCatalogueVenue().getCity(),
                event.getCategory() == null ? null : event.getCategory().getId(),
                event.getCategory() == null ? null : event.getCategory().getName(), event.getEndsAt(),
                event.getVersion(),
                tiers.stream().map(tier -> Tier.from(tier,
                        Math.toIntExact(reservedPerTier.getOrDefault(tier.getId(), 0L)), limitedThreshold))
                        .toList());
    }

    /** Admin projection: no hold information is fetched, tiers read as AVAILABLE. */
    public static EventResponse from(Event event) {
        return from(event, event.activeTiers(), Map.of(), Integer.MAX_VALUE);
    }

    public record Tier(UUID id, String name, BigDecimal price, int maxPerOrder,
            Instant salesStart, Instant salesEnd, Availability availability) {
        static Tier from(TicketTier tier, int reserved, int limitedThreshold) {
            return new Tier(tier.getId(), tier.getName(), tier.getPrice(),
                    tier.getMaxPerOrder(), tier.getSalesStart(), tier.getSalesEnd(),
                    Availability.of(tier.getCapacity() - reserved, limitedThreshold));
        }
    }
}
