package com.ticketflow.paymentservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record WebhookProviderPayload(
        @NotBlank String providerEventId,
        @NotNull UUID paymentId,
        @NotBlank String status) {
}
