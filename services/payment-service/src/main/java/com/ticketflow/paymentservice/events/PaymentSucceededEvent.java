package com.ticketflow.paymentservice.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PaymentSucceededEvent(
        UUID eventId,
        int schemaVersion,
        UUID aggregateId,
        UUID correlationId,
        UUID bookingId,
        UUID customerId,
        UUID paymentEventId,
        BigDecimal amount,
        Instant occurredAt) {

    public static PaymentSucceededEvent of(UUID paymentId, UUID bookingId,
                                           UUID customerId, UUID eventId, BigDecimal amount) {
        return new PaymentSucceededEvent(
                UUID.randomUUID(), 1, paymentId, UUID.randomUUID(),
                bookingId, customerId, eventId, amount, Instant.now());
    }
}
