package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.entities.EventAudit;
import com.ticketflow.eventservice.entities.OutboxEvent;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class EventJournal {
    private final EntityManager store;

    public EventJournal(EntityManager store) { this.store = store; }

    public void audit(UUID eventId, String actor, String action) {
        store.persist(new EventAudit(eventId, actor, action, Instant.now()));
    }

    public void transition(UUID eventId, String actor, String type, UUID correlationId) {
        Instant now = Instant.now();
        store.persist(new EventAudit(eventId, actor, type, now));
        store.persist(new OutboxEvent(type, eventId,
                correlationId == null ? UUID.randomUUID() : correlationId, now));
    }
}
