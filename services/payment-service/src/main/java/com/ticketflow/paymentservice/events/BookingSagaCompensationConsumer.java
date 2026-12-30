package com.ticketflow.paymentservice.events;

import com.ticketflow.paymentservice.service.PaymentService;
import com.ticketflow.kafka.consumer.DomainEventReader;
import com.ticketflow.kafka.exceptions.InvalidEventException;
import com.ticketflow.paymentservice.exceptions.BusinessRuleException;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.kafka.annotation.BackOff;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
@ConditionalOnProperty(name = "ticketflow.payment-saga.enabled", havingValue = "true", matchIfMissing = true)
public class BookingSagaCompensationConsumer {

    private final PaymentService paymentService;
    private final DomainEventReader reader;

    public BookingSagaCompensationConsumer(PaymentService paymentService, DomainEventReader reader) {
        this.paymentService = paymentService;
        this.reader = reader;
    }

    @RetryableTopic(attempts = "4", backOff = @BackOff(delay = 1000, multiplier = 2),
            exclude = {InvalidEventException.class, BusinessRuleException.class}, retryTopicSuffix = ".payment.retry",
            dltTopicSuffix = ".payment.dlq", traversingCauses = "true",
            autoCreateTopics = "true", numPartitions = "3", replicationFactor = "1")
    @KafkaListener(
            topics = "${ticketflow.payment-saga.booking-topic:booking.events.v1}",
            groupId = "${spring.kafka.consumer.group-id:payment-service}")
    public void onBookingEvent(String message) {
        var event = reader.read(message);
        try (var ignored = DomainEventReader.correlationScope(event)) {
            if (!"BookingCancelled".equals(event.eventType())
                    && !"BookingExpired".equals(event.eventType())
                    && !"BookingTicketsCancelled".equals(event.eventType())) {
                return;
            }
            UUID bookingId = UUID.fromString(event.payload().path("bookingId").asString());
            BigDecimal refundAmount = readDecimal(event.payload().path("refundAmount"));
            if (refundAmount != null && refundAmount.signum() > 0) {
                paymentService.handleBookingCompensationEvent(
                        event.eventId(), event.eventType(), bookingId, refundAmount, event.correlationId());
            } else {
                paymentService.handleBookingCompensationEvent(
                        event.eventId(), event.eventType(), bookingId, event.correlationId());
            }
        }
    }

    private static BigDecimal readDecimal(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) return null;
        if (node.isNumber()) return node.decimalValue();
        String text = node.asString(null);
        if (text == null || text.isBlank()) return null;
        try {
            return new BigDecimal(text.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
