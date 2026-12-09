package com.ticketflow.paymentservice.client;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PayableBookingView(
        UUID id,
        Long customerId,
        UUID eventId,
        String eventTitle,
        int quantity,
        BigDecimal totalPrice,
        String status,
        Instant createdAt,
        Instant expiresAt,
        String idempotencyKey) {
}
