package com.ticketflow.eventservice.entities;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** Immutable publication intent; fields correspond to the v1 Kafka envelope. */
@Entity
public class OutboxEvent {
    @Id private UUID eventId;
    @Column(nullable = false) private String eventType;
    @Column(nullable = false) private int version;
    @Column(nullable = false) private Instant occurredAtUtc;
    @Column(nullable = false) private UUID aggregateId;
    @Column(nullable = false) private UUID correlationId;
    @Column(nullable = false) private String payload;
    private Instant sentAt;

    protected OutboxEvent() {}
    public OutboxEvent(String type, UUID aggregateId, UUID correlationId, Instant occurredAt) {
        eventId = UUID.randomUUID();
        eventType = type;
        version = 1;
        occurredAtUtc = occurredAt;
        this.aggregateId = aggregateId;
        this.correlationId = correlationId;
        payload = "{\"eventId\":\"" + aggregateId + "\"}";
    }
}
