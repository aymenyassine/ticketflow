package com.ticketflow.mcpserver.client.view;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record BookingStatusView(
        UUID id,
        UUID eventId,
        String eventTitle,
        int quantity,
        BigDecimal unitPrice,
        BigDecimal totalPrice,
        String status,
        Instant createdAt,
        Instant expiresAt,
        List<BookingLineView> lines) {

    public record BookingLineView(
            UUID id,
            UUID eventId,
            UUID tierId,
            int quantity,
            BigDecimal unitPrice,
            String eventTitle,
            String tierLabel) {
    }
}
