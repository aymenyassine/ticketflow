package com.ticketflow.eventservice.dto;

import com.ticketflow.eventservice.entities.InventoryHold;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record HoldResponse(
        UUID holdId,
        UUID eventId,
        UUID tierId,
        String title,
        int quantity,
        BigDecimal unitPrice,
        BigDecimal total,
        String currency,
        Instant expiresAt) {

    public static HoldResponse from(InventoryHold hold) {
        return new HoldResponse(
                hold.getId(),
                hold.getEventId(),
                hold.getTierId(),
                hold.getEventTitle(),
                hold.getQuantity(),
                hold.getPriceSnapshot(),
                hold.getPriceSnapshot().multiply(BigDecimal.valueOf(hold.getQuantity())),
                "MAD",
                hold.getExpiresAt());
    }
}
