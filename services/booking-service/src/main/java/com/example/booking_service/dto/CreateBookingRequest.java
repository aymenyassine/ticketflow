package com.example.booking_service.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.UUID;

public record CreateBookingRequest(
        @Min(1) Long customerId,
        @NotNull UUID eventId,
        UUID tierId,
        @Min(1) @Max(10) Integer quantity,
        String idempotencyKey,
        @Size(max = 10) List<@NotNull @Valid LineRequest> lines) {

    public CreateBookingRequest(UUID eventId, UUID tierId, int quantity, String idempotencyKey) {
        this(null, eventId, tierId, quantity, idempotencyKey, null);
    }

    public record LineRequest(
            @NotNull UUID tierId,
            @Min(1) @Max(10) int quantity) {}
}
