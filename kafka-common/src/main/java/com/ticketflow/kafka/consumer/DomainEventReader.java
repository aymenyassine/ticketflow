package com.ticketflow.kafka.consumer;

import com.ticketflow.kafka.exceptions.InvalidEventException;
import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.kafka.validation.DomainEventValidator;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class DomainEventReader {
    private final JsonMapper json;
    private final DomainEventValidator validator;

    public DomainEventReader(JsonMapper json, DomainEventValidator validator) {
        this.json = json;
        this.validator = validator;
    }

    public DomainEvent<JsonNode> read(String raw) {
        validator.validate(raw);
        try {
            JsonNode node = json.readTree(raw);
            return DomainEvent.fromOutbox(UUID.fromString(node.path("eventId").asString()),
                    node.path("eventType").asString(), node.path("version").asInt(),
                    Instant.parse(node.path("occurredAtUtc").asString()),
                    UUID.fromString(node.path("aggregateId").asString()),
                    UUID.fromString(node.path("correlationId").asString()), node.path("payload"));
        } catch (Exception ex) {
            throw new InvalidEventException("Cannot read validated event", ex);
        }
    }
}
