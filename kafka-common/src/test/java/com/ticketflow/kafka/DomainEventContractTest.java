package com.ticketflow.kafka;

import com.ticketflow.kafka.exceptions.InvalidEventException;
import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.kafka.validation.DomainEventValidator;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class DomainEventContractTest {
    private final DomainEventValidator validator = new DomainEventValidator();
    private final JsonMapper json = JsonMapper.builder().build();

    @Test void allPackagedExamplesValidate() throws Exception {
        for (String type : List.of("EventPublished", "EventClosed", "BookingConfirmed",
                "PaymentSucceeded", "PaymentFailed", "TicketIssued")) {
            try (var stream = getClass().getResourceAsStream("/contracts/examples/" + type + ".example.json")) {
                assertNotNull(stream, type);
                validator.validate(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
    }

    @Test void rejectsInvalidEnvelopeAndPayload() throws Exception {
        String good;
        try (var stream = getClass().getResourceAsStream("/contracts/examples/PaymentSucceeded.example.json")) {
            good = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        var base = json.readTree(good);
        var missing = base.deepCopy();
        ((tools.jackson.databind.node.ObjectNode) missing).remove("correlationId");
        assertThrows(InvalidEventException.class, () -> validator.validate(json.writeValueAsString(missing)));
        var badPayload = base.deepCopy();
        ((tools.jackson.databind.node.ObjectNode) badPayload.path("payload")).remove("bookingId");
        assertThrows(InvalidEventException.class, () -> validator.validate(json.writeValueAsString(badPayload)));
        var wrongAggregate = base.deepCopy();
        ((tools.jackson.databind.node.ObjectNode) wrongAggregate).put("aggregateId", UUID.randomUUID().toString());
        assertThrows(InvalidEventException.class, () -> validator.validate(json.writeValueAsString(wrongAggregate)));
        var wrongVersion = base.deepCopy();
        ((tools.jackson.databind.node.ObjectNode) wrongVersion).put("version", 2);
        assertThrows(InvalidEventException.class, () -> validator.validate(json.writeValueAsString(wrongVersion)));
        var wrongId = base.deepCopy();
        ((tools.jackson.databind.node.ObjectNode) wrongId).put("eventId", "not-a-uuid");
        assertThrows(InvalidEventException.class, () -> validator.validate(json.writeValueAsString(wrongId)));
        var optional = base.deepCopy();
        ((tools.jackson.databind.node.ObjectNode) optional).put("traceLabel", "optional");
        assertDoesNotThrow(() -> validator.validate(json.writeValueAsString(optional)));
    }

    @Test void outboxReconstructionPreservesIdentityAndUtc() {
        UUID id = UUID.randomUUID(), aggregate = UUID.randomUUID(), correlation = UUID.randomUUID();
        Instant at = Instant.parse("2026-06-16T14:30:00Z");
        var event = DomainEvent.fromOutbox(id, "PaymentSucceeded", 1, at, aggregate, correlation,
                java.util.Map.of("paymentId", aggregate.toString(), "bookingId", UUID.randomUUID().toString()));
        assertEquals(id, event.eventId());
        assertEquals(at, event.occurredAtUtc());
        String serialized = json.writeValueAsString(event);
        assertTrue(serialized.contains("2026-06-16T14:30:00Z"));
        validator.validate(serialized);
    }
}
