package com.example.booking_service.events;

import com.example.booking_service.exceptions.BusinessRuleException;
import com.example.booking_service.exceptions.ResourceNotFoundException;
import com.example.booking_service.service.BookingService;
import com.ticketflow.kafka.constants.KafkaTopics;
import com.ticketflow.kafka.consumer.DomainEventReader;
import com.ticketflow.kafka.exceptions.InvalidEventException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.BackOff;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.stereotype.Component;

/**
 * Consumes payment domain events from Kafka and drives reliable booking confirmation or cancellation.
 */
@Component
@ConditionalOnProperty(name = "ticketflow.booking.payment-consumer.enabled", havingValue = "true", matchIfMissing = true)
public class BookingEventConsumer {
    private static final Logger log = LoggerFactory.getLogger(BookingEventConsumer.class);

    private final BookingService bookingService;
    private final DomainEventReader reader;

    public BookingEventConsumer(BookingService bookingService, DomainEventReader reader) {
        this.bookingService = bookingService;
        this.reader = reader;
    }

    @RetryableTopic(
            attempts = "4",
            backOff = @BackOff(delay = 1000, multiplier = 2),
            exclude = {InvalidEventException.class, BusinessRuleException.class, ResourceNotFoundException.class},
            retryTopicSuffix = ".booking.retry",
            dltTopicSuffix = ".booking.dlq",
            traversingCauses = "true",
            autoCreateTopics = "true",
            numPartitions = "3",
            replicationFactor = "1"
    )
    @KafkaListener(
            topics = "${ticketflow.booking.payment-consumer.payment-topic:" + KafkaTopics.PAYMENT + "}",
            groupId = "${spring.kafka.consumer.group-id:booking-service}"
    )
    public void onPaymentEvent(String message) {
        var event = reader.read(message);
        try (var ignored = DomainEventReader.correlationScope(event)) {
            String eventType = event.eventType();
            if (!"PaymentSucceeded".equals(eventType) && !"PaymentFailed".equals(eventType)) {
                return;
            }
            UUID paymentId = parseUuid(event.payload().path("paymentId").asString(), "paymentId");
            UUID bookingId = parseUuid(event.payload().path("bookingId").asString(), "bookingId");
            log.info("Consuming eventId={} correlationId={} eventType={} bookingId={} paymentId={}",
                    event.eventId(), event.correlationId(), eventType, bookingId, paymentId);
            if ("PaymentSucceeded".equals(eventType)) {
                bookingService.confirmFromPayment(
                        event.eventId(), eventType, bookingId, paymentId, event.correlationId());
            } else {
                bookingService.cancelFromPaymentFailure(
                        event.eventId(), eventType, bookingId, paymentId, event.correlationId());
            }
        }
    }

    private static UUID parseUuid(String raw, String field) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ex) {
            throw new com.ticketflow.kafka.exceptions.InvalidEventException(
                    "Invalid UUID for " + field, ex);
        }
    }
}
