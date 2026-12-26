package com.ticketflow.ticketservice;

import java.time.Instant;
import java.util.UUID;

public record Ticket(UUID id, UUID bookingId, UUID bookingLineId, long customerId,
                     UUID eventId, TicketStatus status, Instant issuedAt, Instant usedAt) {}
