package com.ticketflow.paymentservice.dto;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record CreatePaymentAttemptRequest(
        @NotNull UUID bookingId,
        String idempotencyKey,
        String simulatedOutcome) {
}
