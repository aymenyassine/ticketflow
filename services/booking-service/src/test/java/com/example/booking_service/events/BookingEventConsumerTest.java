package com.example.booking_service.events;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

import com.example.booking_service.service.BookingService;
import com.ticketflow.kafka.consumer.DomainEventReader;
import com.ticketflow.kafka.exceptions.InvalidEventException;
import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.kafka.validation.DomainEventValidator;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class BookingEventConsumerTest {

    private final BookingService bookingService = mock(BookingService.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private final DomainEventReader reader = new DomainEventReader(json, new DomainEventValidator());
    private final BookingEventConsumer consumer = new BookingEventConsumer(bookingService, reader);

    @Test
    void paymentSucceededDelegatesToConfirmFromPayment() {
        UUID paymentId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();
        var event = DomainEvent.create(
                "PaymentSucceeded",
                paymentId,
                correlationId,
                Map.of("paymentId", paymentId.toString(), "bookingId", bookingId.toString())
        );

        consumer.onPaymentEvent(json.writeValueAsString(event));

        verify(bookingService).confirmFromPayment(
                event.eventId(), "PaymentSucceeded", bookingId, paymentId, correlationId);
    }

    @Test
    void paymentFailedDelegatesToCancelFromPaymentFailure() {
        UUID paymentId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();
        var event = DomainEvent.create(
                "PaymentFailed",
                paymentId,
                correlationId,
                Map.of("paymentId", paymentId.toString(), "bookingId", bookingId.toString())
        );

        consumer.onPaymentEvent(json.writeValueAsString(event));

        verify(bookingService).cancelFromPaymentFailure(
                event.eventId(), "PaymentFailed", bookingId, paymentId, correlationId);
    }

    @Test
    void irrelevantPaymentEventIsIgnored() {
        UUID paymentId = UUID.randomUUID();
        var event = DomainEvent.create(
                "PaymentRefunded",
                paymentId,
                UUID.randomUUID(),
                Map.of("paymentId", paymentId.toString(), "bookingId", UUID.randomUUID().toString())
        );

        consumer.onPaymentEvent(json.writeValueAsString(event));

        verifyNoInteractions(bookingService);
    }

    @Test
    void invalidPayloadThrowsInvalidEventException() {
        assertThrows(InvalidEventException.class, () -> consumer.onPaymentEvent("{not-json"));
        verifyNoInteractions(bookingService);
    }
}
