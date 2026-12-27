package com.ticketflow.ticketservice;

import com.ticketflow.kafka.constants.KafkaTopics;
import com.ticketflow.kafka.consumer.DomainEventReader;
import com.ticketflow.kafka.exceptions.InvalidEventException;
import java.util.UUID;
import org.springframework.kafka.annotation.*;
import org.springframework.stereotype.Component;

@Component
public class BookingConfirmedConsumer {
    private final DomainEventReader reader;
    private final BookingTicketFeignClient bookings;
    private final ServiceTokenProvider tokens;
    private final TicketService service;
    private final TicketRepo tickets;

    BookingConfirmedConsumer(DomainEventReader reader, BookingTicketFeignClient bookings,
                             ServiceTokenProvider tokens, TicketService service, TicketRepo tickets) {
        this.reader = reader;
        this.bookings = bookings;
        this.tokens = tokens;
        this.service = service;
        this.tickets = tickets;
    }

    @RetryableTopic(attempts = "3", backOff = @BackOff(delay = 1000, multiplier = 2),
            exclude = InvalidEventException.class, traversingCauses = "true",
            retryTopicSuffix = ".ticket.retry", dltTopicSuffix = ".ticket.dlq",
            numPartitions = "3", replicationFactor = "1", autoStartDltHandler = "false")
    @KafkaListener(topics = KafkaTopics.BOOKING, groupId = "${spring.kafka.consumer.group-id}",
            autoStartup = "${ticketflow.ticket.listener:true}")
    public void consume(String raw) {
        var event = reader.read(raw);
        try (var ignored = DomainEventReader.correlationScope(event)) {
            UUID id = event.aggregateId();
            if ("BookingCancelled".equals(event.eventType())) {
                service.cancel(event.eventId(), id);
                return;
            }
            if (!"BookingConfirmed".equals(event.eventType()) || tickets.alreadyHandled(id)) return;
            var payload = event.payload();
            String token = tokens.authorizationHeader();
            ConfirmedBookingView booking;
            try {
                booking = bookings.confirmed(id, token);
            } catch (RuntimeException failure) {
                for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                    if (cause instanceof feign.FeignException.Unauthorized) tokens.invalidate(token);
                }
                throw failure;
            }
            if (booking == null) throw new IllegalStateException("Missing Booking response");
            var seats = booking.seats(id, payload.path("customerId").asLong(),
                    UUID.fromString(payload.path("eventId").asString()), payload.path("quantity").asInt());
            service.issue(event.eventId(), event.correlationId(), booking, seats);
        }
    }
}
