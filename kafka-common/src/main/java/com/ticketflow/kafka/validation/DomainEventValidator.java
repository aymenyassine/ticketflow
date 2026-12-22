package com.ticketflow.kafka.validation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.ticketflow.kafka.exceptions.InvalidEventException;
import java.io.InputStream;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Validates the packaged TF-003 schemas without relying on the working directory. */
public final class DomainEventValidator {
    private final ObjectMapper mapper = new ObjectMapper();
    private final JsonSchema envelope;
    private final Map<String, JsonSchema> payloadSchemas = new HashMap<>();
    private static final Map<String, String> AGGREGATE_FIELDS = Map.of(
            "EventPublished", "eventId", "EventClosed", "eventId",
            "BookingConfirmed", "bookingId", "PaymentSucceeded", "paymentId",
            "PaymentFailed", "paymentId", "TicketIssued", "ticketId");

    public DomainEventValidator() {
        try {
            JsonSchemaFactory factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);
            envelope = factory.getSchema(resource("envelope"));
            for (String type : AGGREGATE_FIELDS.keySet()) {
                var schema = mapper.readTree(resource(type));
                payloadSchemas.put(type, factory.getSchema(schema.path("allOf").get(1).path("properties").path("payload")));
            }
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to load packaged Kafka contracts", ex);
        }
    }

    private InputStream resource(String name) {
        InputStream stream = getClass().getResourceAsStream("/contracts/events/" + name + ".schema.json");
        if (stream == null) throw new IllegalStateException("Missing contract: " + name);
        return stream;
    }

    public void validate(String raw) {
        try {
            var node = mapper.readTree(raw);
            if (node == null || !node.isObject()) throw new InvalidEventException("Event must be a JSON object");
            var errors = envelope.validate(node);
            if (!errors.isEmpty()) throw new InvalidEventException("Invalid envelope: " + errors);
            String type = node.path("eventType").asText();
            String date = node.path("occurredAtUtc").asText();
            if (!date.endsWith("Z")) throw new InvalidEventException("occurredAtUtc must use UTC Z");
            Instant.parse(date);
            for (String field : new String[]{"eventId", "aggregateId", "correlationId"}) {
                UUID.fromString(node.path(field).asText());
            }
            JsonSchema schema = payloadSchemas.get(type);
            if (schema == null) {
                if (!type.equals("BookingCancelled") && !type.equals("BookingExpired") && !type.equals("PaymentRefunded"))
                    throw new InvalidEventException("Unknown event type: " + type);
                String field = type.startsWith("Booking") ? "bookingId" : "paymentId";
                UUID identifier = UUID.fromString(node.path("payload").path(field).asText());
                if (!identifier.equals(UUID.fromString(node.path("aggregateId").asText())))
                    throw new InvalidEventException("aggregateId differs from payload." + field);
                return;
            }
            errors = schema.validate(node.path("payload"));
            if (!errors.isEmpty()) throw new InvalidEventException("Invalid payload for " + type + ": " + errors);
            String aggregateField = AGGREGATE_FIELDS.get(type);
            if (!UUID.fromString(node.path("aggregateId").asText())
                    .equals(UUID.fromString(node.path("payload").path(aggregateField).asText())))
                throw new InvalidEventException("aggregateId differs from payload." + aggregateField);
        } catch (InvalidEventException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new InvalidEventException("Invalid event JSON or field", ex);
        }
    }
}
