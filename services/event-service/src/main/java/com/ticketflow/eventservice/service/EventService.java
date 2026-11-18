package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.dto.*;
import com.ticketflow.eventservice.entities.*;
import com.ticketflow.eventservice.exceptions.ResourceNotFoundException;
import com.ticketflow.eventservice.repos.EventRepo;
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
    public EventService(EventRepo events) { this.events = events; }
    public EventResponse create(EventRequest request, JwtAuthenticationToken actor) { return EventResponse.from(events.save(new Event(request, actor.getName()))); }
    public EventResponse update(UUID id, EventRequest request, JwtAuthenticationToken actor) {
        Event event = managedEvent(id, actor);
        event.update(request);
        return EventResponse.from(event);
    }
    public EventResponse publish(UUID id, JwtAuthenticationToken actor) {
        Event event = managedEvent(id, actor);
        event.publish();
        return EventResponse.from(event);
    }
    public EventResponse close(UUID id, JwtAuthenticationToken actor) {
        Event event = managedEvent(id, actor);
        event.close();
        return EventResponse.from(event);
    }
    @Transactional(readOnly = true)
    public EventResponse get(UUID id, JwtAuthenticationToken actor) { return EventResponse.from(managedEvent(id, actor)); }
    @Transactional(readOnly = true)
    public EventResponse getPublished(UUID id) {
        Event event = find(id);
        if (event.getStatus() != EventStatus.PUBLISHED) throw new ResourceNotFoundException("Published event", id);
        return EventResponse.from(event);
    }
    @Transactional(readOnly = true)
    public List<EventResponse> listPublished(String venue) {
        List<Event> result = venue == null || venue.isBlank()
                ? events.findByStatusOrderByStartsAtAsc(EventStatus.PUBLISHED)
                : events.findByStatusAndVenueIgnoreCaseOrderByStartsAtAsc(EventStatus.PUBLISHED, venue.trim());
        return result.stream().map(EventResponse::from).toList();
    }
    @Transactional(readOnly = true)
    public List<EventResponse> listAll(JwtAuthenticationToken actor) {
        List<Event> visible = isAdmin(actor) ? events.findAll(Sort.by("startsAt"))
                : events.findByOrganizerSubjectOrderByStartsAtAsc(actor.getName());
        return visible.stream().map(EventResponse::from).toList();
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
