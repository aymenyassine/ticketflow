package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.dto.Availability;
import com.ticketflow.eventservice.dto.EventResponse;
import com.ticketflow.eventservice.dto.EventSearchRequest;
import com.ticketflow.eventservice.dto.PublicEventPage;
import com.ticketflow.eventservice.dto.PublicEventResponse;
import com.ticketflow.eventservice.entities.Event;
import com.ticketflow.eventservice.entities.EventStatus;
import com.ticketflow.eventservice.entities.TicketTier;
import com.ticketflow.eventservice.exceptions.ResourceNotFoundException;
import com.ticketflow.eventservice.repos.EventRepo;
import com.ticketflow.eventservice.repos.InventoryHoldRepo;
import com.ticketflow.eventservice.repos.TicketTierRepo;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Public catalogue: only PUBLISHED events are searchable and readable. Stock
 * data is translated to the coarse Availability indicator before it leaves
 * this service, and organizer-internal fields are never mapped.
 */
@Service
@Transactional(readOnly = true)
public class EventCatalogueService {

    private final EventRepo events;
    private final TicketTierRepo tiers;
    private final InventoryHoldRepo holds;

    @Value("${ticketflow.catalogue.limited-threshold:10}")
    private int limitedThreshold;

    public EventCatalogueService(EventRepo events, TicketTierRepo tiers, InventoryHoldRepo holds) {
        this.events = events;
        this.tiers = tiers;
        this.holds = holds;
    }

    public PublicEventPage search(EventSearchRequest request) {
        Pageable pageable = request.toPageable();
        Page<Event> page = events.findAll(EventSpecifications.publishedSearch(request), pageable);
        List<UUID> eventIds = page.getContent().stream().map(Event::getId).toList();
        Map<UUID, List<TicketTierRepo.ActiveTierRow>> tierRows = eventIds.isEmpty() ? Map.of()
                : tiers.findActiveTierRowsByEventIds(eventIds).stream()
                        .collect(Collectors.groupingBy(TicketTierRepo.ActiveTierRow::getEventId));
        Map<UUID, Long> reserved = reservedByTier(tierRows.values().stream()
                .flatMap(List::stream).map(TicketTierRepo.ActiveTierRow::getTierId).toList());

        Page<PublicEventResponse> mapped = page.map(event -> PublicEventResponse.from(event,
                overallAvailability(tierRows.getOrDefault(event.getId(), List.of()), reserved)));
        return PublicEventPage.of(mapped, request.sortField() + "," + (request.sortDescending() ? "desc" : "asc"));
    }

    public EventResponse getPublished(UUID id) {
        Event event = events.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Published event", id));
        if (event.getStatus() != EventStatus.PUBLISHED)
            throw new ResourceNotFoundException("Published event", id);
        List<TicketTier> activeTiers = tiers.findActiveByEventId(id);
        Map<UUID, Long> reserved = reservedByTier(activeTiers.stream().map(TicketTier::getId).toList());
        return EventResponse.from(event, activeTiers, reserved, limitedThreshold);
    }

    private Availability overallAvailability(List<TicketTierRepo.ActiveTierRow> rows, Map<UUID, Long> reserved) {
        return Availability.best(rows.stream()
                .map(row -> Availability.of(row.getCapacity()
                        - Math.toIntExact(reserved.getOrDefault(row.getTierId(), 0L)), limitedThreshold))
                .toList());
    }

    private Map<UUID, Long> reservedByTier(List<UUID> tierIds) {
        if (tierIds.isEmpty()) return new HashMap<>();
        Map<UUID, Long> reserved = new HashMap<>();
        for (InventoryHoldRepo.TierReservation row : holds.reservedByTierIdIn(tierIds, Instant.now()))
            reserved.put(row.getTierId(), row.getReserved());
        return reserved;
    }
}
