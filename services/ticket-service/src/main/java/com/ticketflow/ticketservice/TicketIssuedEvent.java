package com.ticketflow.ticketservice;

import java.util.UUID;

public record TicketIssuedEvent(UUID ticketId, UUID bookingId, long customerId, UUID eventId) {}
