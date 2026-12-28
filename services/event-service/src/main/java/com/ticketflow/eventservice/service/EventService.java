package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.dto.*;
import com.ticketflow.eventservice.entities.*;
import com.ticketflow.eventservice.exceptions.ResourceNotFoundException;
import com.ticketflow.eventservice.repos.*;
import com.ticketflow.eventservice.exceptions.BusinessRuleException;
import com.ticketflow.security.audit.AuditService;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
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
    private final AuditService audit;

    public EventService(EventRepo events, VenueRepo venues, CategoryRepo categories, EventJournal journal) {
        this(events, venues, categories, journal, new AuditService());
    }

    @Autowired
    public EventService(
            EventRepo events,
            VenueRepo venues,
            CategoryRepo categories,
            EventJournal journal,
            ObjectProvider<AuditService> auditProvider) {
        this(events, venues, categories, journal, auditProvider.getIfAvailable(AuditService::new));
    }

    EventService(EventRepo events, VenueRepo venues, CategoryRepo categories, EventJournal journal, AuditService audit) {
        this.events = events;
        this.venues = venues;
        this.categories = categories;
        this.journal = journal;
        this.audit = audit;
    }

    public AdminEventResponse create(EventRequest request, JwtAuthenticationToken actor) {
        Event event = new Event(actor.getName());
        edit(event, request);
        events.saveAndFlush(event);
        journal.audit(event.getId(), actor.getName(), "Created");
        audit.recordSuccess(actor.getName(), "EVENT_CREATE", "event:" + event.getId());
        return AdminEventResponse.from(event);
    }

    public AdminEventResponse update(UUID id, EventRequest request, JwtAuthenticationToken actor) {
        Event event = managedEvent(id, actor);
        edit(event, request);
        events.flush();
        journal.audit(id, actor.getName(), "Updated");
        audit.recordSuccess(actor.getName(), "EVENT_UPDATE", "event:" + id);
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
        audit.recordSuccess(actor.getName(), "EVENT_PUBLISH", "event:" + id);
        return AdminEventResponse.from(event);
    }

    public AdminEventResponse close(UUID id, JwtAuthenticationToken actor, UUID correlationId) {
        Event event = managedEvent(id, actor);
        event.close();
        events.flush();
        journal.transition(id, actor.getName(), "EventClosed", correlationId);
        audit.recordSuccess(actor.getName(), "EVENT_CLOSE", "event:" + id);
        return AdminEventResponse.from(event);
    }

    @Transactional(readOnly = true)
    public AdminEventResponse get(UUID id, JwtAuthenticationToken actor) {
        return AdminEventResponse.from(managedEvent(id, actor));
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
