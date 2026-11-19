package com.ticketflow.eventservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.util.UUID;

public record HoldRequest(
        @NotNull UUID bookingId,
        @NotNull UUID tierId,
        @Positive int quantity,
        @NotBlank String idempotencyKey) {}
