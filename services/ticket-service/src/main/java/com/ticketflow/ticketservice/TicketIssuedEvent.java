package com.ticketflow.ticketservice;

import java.util.UUID;

public record TicketIssuedEvent(
        UUID ticketId,
        UUID bookingId,
        long customerId,
        UUID eventId,
        Integer seatNo,
        String tierLabel,
        Integer quantity) {

    public TicketIssuedEvent(UUID ticketId, UUID bookingId, long customerId, UUID eventId) {
        this(ticketId, bookingId, customerId, eventId, null, null, null);
    }
}
