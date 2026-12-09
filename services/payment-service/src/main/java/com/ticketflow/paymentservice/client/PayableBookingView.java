package com.ticketflow.paymentservice.client;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PayableBookingView(
        UUID id,
        UUID customerId,
        UUID eventId,
        BigDecimal totalPrice,
        String status,
        Instant expiresAt) {}
