package com.ticketflow.eventservice.dto;

import com.ticketflow.eventservice.entities.HoldStatus;
import com.ticketflow.eventservice.entities.InventoryHold;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record HoldResponse(
        UUID holdId,
        UUID tierId,
        BigDecimal priceSnapshot,
        Instant expiresAt,
        HoldStatus status) {

    public static HoldResponse from(InventoryHold hold) {
        return new HoldResponse(
                hold.getId(),
                hold.getTierId(),
                hold.getPriceSnapshot(),
                hold.getExpiresAt(),
                hold.getStatus());
    }
}
