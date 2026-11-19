package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.dto.*;
import com.ticketflow.eventservice.entities.*;
import com.ticketflow.eventservice.exceptions.ResourceNotFoundException;
import com.ticketflow.eventservice.repos.*;
import com.ticketflow.eventservice.exceptions.BusinessRuleException;
import java.util.List;
import java.util.UUID;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class EventService {
    private final EventRepo events;
    private final VenueRepo venues;
    private final CategoryRepo categories;
    private final EventJournal journal;
    private final TicketTierRepo tiers;

    public EventService(EventRepo events, VenueRepo venues, CategoryRepo categories, TicketTierRepo tiers, EventJournal journal) {
        this.events = events;
        this.tiers = tiers;
        this.venues = venues;
        this.categories = categories;
        this.journal = journal;
    }

    public AdminEventResponse create(EventRequest request, JwtAuthenticationToken actor) {
        Event event = new Event(actor.getName());
        edit(event, request);
        events.saveAndFlush(event);
        journal.audit(event.getId(), actor.getName(), "Created");
        return AdminEventResponse.from(event);
    }

    public AdminEventResponse update(UUID id, EventRequest request, JwtAuthenticationToken actor) {
        Event event = managedEvent(id, actor);
        edit(event, request);
        events.flush();
        journal.audit(id, actor.getName(), "Updated");
        return AdminEventResponse.from(event);
    }

    private void edit(Event event, EventRequest request) {
        Venue venue = request.venueId() == null ? null : venues.findById(request.venueId())
                .orElseThrow(() -> new ResourceNotFoundException("Venue", request.venueId()));
        Category category = request.categoryId() == null ? null : categories.findById(request.categoryId())
                .orElseThrow(() -> new ResourceNotFoundException("Category", request.categoryId()));
        event.edit(request, venue, category);
    }

    public AdminEventResponse publish(UUID id, JwtAuthenticationToken actor, UUID correlationId) {
        Event event = managedEvent(id, actor);
        if (event.getCatalogueVenue() != null && event.getEndsAt() != null) {
            // Serialize publications for the same venue, including when its schedule is initially empty.
            UUID venueId = event.getCatalogueVenue().getId();
            venues.lockForPublication(venueId);
            if (!events.overlappingPublished(venueId, event.getStartsAt(), event.getEndsAt(), id).isEmpty())
                throw new BusinessRuleException("Venue already booked for this time");
        }
        event.publish();
        events.flush();
        journal.transition(id, actor.getName(), "EventPublished", correlationId);
        return AdminEventResponse.from(event);
    }

    public AdminEventResponse close(UUID id, JwtAuthenticationToken actor, UUID correlationId) {
        Event event = managedEvent(id, actor);
        event.close();
        events.flush();
        journal.transition(id, actor.getName(), "EventClosed", correlationId);
        return AdminEventResponse.from(event);
    }

    @Transactional(readOnly = true)
    public AdminEventResponse get(UUID id, JwtAuthenticationToken actor) {
        return AdminEventResponse.from(managedEvent(id, actor));
    }
    @Transactional(readOnly = true)
    public EventResponse getPublished(UUID id) {
        Event event = find(id);
        if (event.getStatus() != EventStatus.PUBLISHED) throw new ResourceNotFoundException("Published event", id);
        return EventResponse.from(event, tiers.findByEventIdAndActiveTrueOrderByNameAsc(id));
    }
    @Transactional(readOnly = true)
    public List<EventResponse> listPublished(String venue) {
        List<Event> result = venue == null || venue.isBlank()
                ? events.findByStatusOrderByStartsAtAsc(EventStatus.PUBLISHED)
                : events.findByStatusAndVenueIgnoreCaseOrderByStartsAtAsc(EventStatus.PUBLISHED, venue.trim());
        return result.stream().map(EventResponse::from).toList();
    }
    @Transactional(readOnly = true)
    public List<AdminEventResponse> listAll(JwtAuthenticationToken actor) {
        List<Event> visible = isAdmin(actor) ? events.findAll(Sort.by("startsAt"))
                : events.findByOrganizerSubjectOrderByStartsAtAsc(actor.getName());
        return visible.stream().map(AdminEventResponse::from).toList();
    }
    private boolean isAdmin(JwtAuthenticationToken actor) {
        return actor.getAuthorities().contains(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }

    private Event managedEvent(UUID id, JwtAuthenticationToken actor) {
        if (isAdmin(actor)) return find(id);
        return events.findByIdAndOrganizerSubject(id, actor.getName())
                .orElseThrow(() -> new ResourceNotFoundException("Event", id));
    }

    private Event find(UUID id) {
        return events.findById(id).orElseThrow(() -> new ResourceNotFoundException("Event", id));
    }
}
