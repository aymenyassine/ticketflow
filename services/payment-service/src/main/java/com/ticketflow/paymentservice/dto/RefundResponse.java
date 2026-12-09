package com.ticketflow.paymentservice.dto;

import com.ticketflow.paymentservice.entities.Refund;
import com.ticketflow.paymentservice.entities.RefundStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record RefundResponse(
        UUID id,
        UUID paymentAttemptId,
        BigDecimal amount,
        String currency,
        String reason,
        RefundStatus status,
        String idempotencyKey,
        Instant createdAt) {

    public static RefundResponse from(Refund refund) {
        return new RefundResponse(
                refund.getId(),
                refund.getPaymentAttemptId(),
                refund.getAmount(),
                refund.getCurrency(),
                refund.getReason(),
                refund.getStatus(),
                refund.getIdempotencyKey(),
                refund.getCreatedAt());
    }
}
