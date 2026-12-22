package com.ticketflow.kafka.model;

import java.time.Instant;
import java.util.UUID;

public record DomainEvent<T>(UUID eventId, String eventType, Integer version,
                             Instant occurredAtUtc, UUID aggregateId, UUID correlationId, T payload) {
    public static <T> DomainEvent<T> create(String type, UUID aggregateId, UUID correlationId, T payload) {
        return new DomainEvent<>(UUID.randomUUID(), type, 1, Instant.now(), aggregateId, correlationId, payload);
    }

    public static <T> DomainEvent<T> fromOutbox(UUID eventId, String type, int version,
            Instant occurredAtUtc, UUID aggregateId, UUID correlationId, T payload) {
        return new DomainEvent<>(eventId, type, version, occurredAtUtc, aggregateId, correlationId, payload);
    }
}
