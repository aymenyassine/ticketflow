package com.ticketflow.paymentservice.events;

import com.ticketflow.paymentservice.service.PaymentService;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnProperty(name = "ticketflow.payment-saga.enabled", havingValue = "true", matchIfMissing = true)
public class BookingSagaCompensationConsumer {

    private static final Logger log = LoggerFactory.getLogger(BookingSagaCompensationConsumer.class);

    private final PaymentService paymentService;
    private final JsonMapper json;

    public BookingSagaCompensationConsumer(PaymentService paymentService, JsonMapper json) {
        this.paymentService = paymentService;
        this.json = json;
    }

    @KafkaListener(
            topics = "${ticketflow.payment-saga.booking-topic:booking.events.v1}",
            groupId = "${spring.kafka.consumer.group-id:payment-service}")
    public void onBookingEvent(String message) {
        JsonNode root;
        try {
            root = json.readTree(message);
        } catch (JacksonException ex) {
            log.warn("Ignoring malformed booking event JSON: {}", ex.getMessage());
            return;
        }

        UUID eventId = parseUuid(root, "eventId");
        String eventType = textOrNull(root, "eventType");
        UUID correlationId = parseUuid(root, "correlationId");
        JsonNode payload = root.get("payload");
        UUID bookingId = payload != null ? parseUuid(payload, "bookingId") : null;

        if (eventId == null || eventType == null || eventType.isBlank() || bookingId == null) {
            log.warn("Ignoring booking event missing required envelope fields (eventId={}, eventType={}, bookingId={})",
                    eventId, eventType, bookingId);
            return;
        }

        paymentService.handleBookingCompensationEvent(eventId, eventType, bookingId, correlationId);
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode child = node.get(field);
        return (child != null && !child.isNull()) ? child.asString() : null;
    }

    private static UUID parseUuid(JsonNode node, String field) {
        String raw = textOrNull(node, field);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
