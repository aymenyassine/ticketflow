package com.ticketflow.eventservice.dto;

import com.ticketflow.eventservice.entities.Category;
import com.ticketflow.eventservice.entities.Event;
import com.ticketflow.eventservice.entities.Venue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Public catalogue summary. Deliberately excludes organizer identity, internal
 * versioning details other than the catalogue version, raw capacity and any
 * hold or stock data.
 */
public record PublicEventResponse(
        UUID id, String title, Instant startsAt, Instant endsAt,
        String city, UUID categoryId, String categoryName,
        BigDecimal startingPrice, Availability availability, long catalogVersion) {

    public static PublicEventResponse from(Event event, Availability availability) {
        Venue venue = event.getCatalogueVenue();
        Category category = event.getCategory();
        return new PublicEventResponse(event.getId(), event.getTitle(), event.getStartsAt(), event.getEndsAt(),
                venue == null ? null : venue.getCity(),
                category == null ? null : category.getId(),
                category == null ? null : category.getName(),
                event.getPrice(), availability, event.getVersion());
    }
}
