package com.ticketflow.paymentservice.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PaymentFailedEvent(
        UUID eventId,
        int schemaVersion,
        UUID aggregateId,
        UUID correlationId,
        UUID bookingId,
        UUID customerId,
        UUID paymentEventId,
        BigDecimal amount,
        String failureReason,
        Instant occurredAt) {

    public static PaymentFailedEvent of(UUID paymentId, UUID bookingId,
                                        UUID customerId, UUID eventId,
                                        BigDecimal amount, String reason) {
        return new PaymentFailedEvent(
                UUID.randomUUID(), 1, paymentId, UUID.randomUUID(),
                bookingId, customerId, eventId, amount, reason, Instant.now());
    }
}
