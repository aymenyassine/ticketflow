package com.ticketflow.eventservice.entities;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
public class EventAudit {
    @Id @GeneratedValue(strategy = GenerationType.UUID) private UUID id;
    @Column(nullable = false) private UUID eventId;
    @Column(nullable = false) private String actor;
    @Column(nullable = false) private String action;
    @Column(nullable = false) private Instant occurredAt;

    protected EventAudit() {}
    public EventAudit(UUID eventId, String actor, String action, Instant occurredAt) {
        this.eventId = eventId;
        this.actor = actor;
        this.action = action;
        this.occurredAt = occurredAt;
    }
}
