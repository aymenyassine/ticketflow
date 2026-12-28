package com.ticketflow.kafka.consumer;

import com.ticketflow.kafka.exceptions.InvalidEventException;
import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.kafka.validation.DomainEventValidator;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.MDC;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class DomainEventReader {
    private static final String CORRELATION_MDC_KEY = "correlationId";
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

    public interface CorrelationScope extends AutoCloseable {
        @Override
        void close();
    }

    /**
     * Binds the event's correlationId to SLF4J MDC for the duration of the returned scope.
     */
    public static CorrelationScope correlationScope(DomainEvent<?> event) {
        String previous = MDC.get(CORRELATION_MDC_KEY);
        if (event != null && event.correlationId() != null) {
            MDC.put(CORRELATION_MDC_KEY, event.correlationId().toString());
        }
        return () -> {
            if (previous != null) {
                MDC.put(CORRELATION_MDC_KEY, previous);
            } else {
                MDC.remove(CORRELATION_MDC_KEY);
            }
        };
    }
}
