package com.ticketflow.paymentservice.events;

import com.ticketflow.kafka.consumer.DomainEventReader;
import com.ticketflow.kafka.exceptions.InvalidEventException;
import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.kafka.validation.DomainEventValidator;
import com.ticketflow.paymentservice.service.PaymentService;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BookingSagaCompensationConsumerTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final PaymentService service = mock(PaymentService.class);
    private final BookingSagaCompensationConsumer consumer = new BookingSagaCompensationConsumer(
            service, new DomainEventReader(json, new DomainEventValidator()));

    @Test void invalidJsonIsPermanentFailure() {
        assertThrows(InvalidEventException.class, () -> consumer.onBookingEvent("{broken"));
        verifyNoInteractions(service);
    }

    @Test void validIrrelevantEventIsIgnored() {
        UUID booking = UUID.randomUUID();
        consumer.onBookingEvent(json.writeValueAsString(DomainEvent.create("BookingConfirmed", booking,
                UUID.randomUUID(), Map.of("bookingId", booking.toString(), "customerId", 1,
                        "eventId", UUID.randomUUID().toString(), "quantity", 1))));
        verifyNoInteractions(service);
    }

    @Test void compensationUsesValidatedIdentifiers() {
        UUID booking = UUID.randomUUID(), correlation = UUID.randomUUID();
        var event = DomainEvent.create("BookingCancelled", booking, correlation,
                Map.of("bookingId", booking.toString()));
        consumer.onBookingEvent(json.writeValueAsString(event));
        verify(service).handleBookingCompensationEvent(event.eventId(), "BookingCancelled", booking, correlation);
    }
}
