package com.example.booking_service.dto;

import jakarta.validation.constraints.*;
import java.util.UUID;

public record CreateBookingRequest(
        @NotNull UUID tierId,
        @Min(1) @Max(10) int quantity,
        @NotBlank String idempotencyKey) {}
