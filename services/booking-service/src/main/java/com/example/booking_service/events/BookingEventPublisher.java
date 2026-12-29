package com.example.booking_service.events;

import com.example.booking_service.entities.Booking;
import com.example.booking_service.entities.BookingLine;
import com.example.booking_service.entities.OutboxEvent;
import com.example.booking_service.repos.OutboxEventRepo;
import com.ticketflow.kafka.model.DomainEvent;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Persists booking domain events to the transactional outbox inside the caller's active database transaction.
 */
@Service
public class BookingEventPublisher {

    private final OutboxEventRepo outbox;
    private final JsonMapper json;

    public BookingEventPublisher(OutboxEventRepo outbox, JsonMapper json) {
        this.outbox = outbox;
        this.json = json;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void publishBookingConfirmed(Booking booking, UUID correlationId) {
        enqueue("BookingConfirmed", booking, correlationId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void publishBookingCancelled(Booking booking, UUID correlationId) {
        enqueue("BookingCancelled", booking, correlationId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void publishBookingExpired(Booking booking, UUID correlationId) {
        enqueue("BookingExpired", booking, correlationId);
    }

    private void enqueue(String eventType, Booking booking, UUID correlationId) {
        UUID effectiveCorrelation = correlationId != null ? correlationId : UUID.randomUUID();
        String tierLabel = booking.getLines() == null ? null : booking.getLines().stream()
                .map(BookingLine::getTierLabel)
                .filter(Objects::nonNull)
                .filter(label -> !label.isBlank())
                .findFirst()
                .orElse(null);
        BookingEventPayload payload = new BookingEventPayload(
                booking.getId(),
                booking.getCustomerId(),
                booking.getEventId(),
                booking.getQuantity(),
                booking.getEventTitle(),
                tierLabel,
                booking.getTotalPrice()
        );
        DomainEvent<BookingEventPayload> event = DomainEvent.create(
                eventType,
                booking.getId(),
                effectiveCorrelation,
                payload
        );
        String payloadJson = json.writeValueAsString(event.payload());
        outbox.save(new OutboxEvent(
                event.eventId(),
                event.eventType(),
                event.version(),
                event.occurredAtUtc(),
                event.aggregateId(),
                event.correlationId(),
                payloadJson
        ));
    }

    public record BookingEventPayload(
            UUID bookingId,
            Long customerId,
            UUID eventId,
            int quantity,
            String eventTitle,
            String tierLabel,
            BigDecimal totalPrice) {
        public BookingEventPayload(UUID bookingId, Long customerId, UUID eventId, int quantity) {
            this(bookingId, customerId, eventId, quantity, null, null, null);
        }
    }
}
