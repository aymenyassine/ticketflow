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

    public UUID getEventId() { return eventId; }
    public String getEventType() { return eventType; }
    public int getVersion() { return version; }
    public Instant getOccurredAtUtc() { return occurredAtUtc; }
    public UUID getAggregateId() { return aggregateId; }
    public UUID getCorrelationId() { return correlationId; }
    public String getPayload() { return payload; }

    public void markSent(Instant at) {
        sentAt = at;
    }
}
