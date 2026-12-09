package com.ticketflow.paymentservice.dto;

import com.ticketflow.paymentservice.entities.PaymentAttempt;
import com.ticketflow.paymentservice.entities.PaymentStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PaymentAttemptResponse(
        UUID id,
        UUID bookingId,
        Long customerId,
        BigDecimal amount,
        String currency,
        PaymentStatus status,
        String idempotencyKey,
        String providerReference,
        String failureReason,
        Instant createdAt,
        Instant updatedAt) {

    public static PaymentAttemptResponse from(PaymentAttempt attempt) {
        return new PaymentAttemptResponse(
                attempt.getId(),
                attempt.getBookingId(),
                attempt.getCustomerId(),
                attempt.getAmount(),
                attempt.getCurrency(),
                attempt.getStatus(),
                attempt.getIdempotencyKey(),
                attempt.getProviderReference(),
                attempt.getFailureReason(),
                attempt.getCreatedAt(),
                attempt.getUpdatedAt());
    }
}
