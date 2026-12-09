package com.ticketflow.paymentservice.dto;

import com.ticketflow.paymentservice.entities.PaymentAttempt;
import com.ticketflow.paymentservice.entities.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PaymentResponse(
        UUID id,
        UUID bookingId,
        BigDecimal amount,
        PaymentStatus status,
        String failureReason,
        Instant createdAt,
        Instant resolvedAt) {

    public static PaymentResponse from(PaymentAttempt attempt) {
        return new PaymentResponse(
                attempt.getId(),
                attempt.getBookingId(),
                attempt.getAmount(),
                attempt.getStatus(),
                attempt.getFailureReason(),
                attempt.getCreatedAt(),
                attempt.getResolvedAt());
    }
}
