package com.ticketflow.paymentservice.events;

import java.math.BigDecimal;
import java.util.UUID;

public record PaymentRefundedEvent(
        UUID refundId,
        UUID paymentId,
        UUID bookingId,
        BigDecimal amount,
        String currency,
        String reason,
        Long customerId) {
    public PaymentRefundedEvent(
            UUID refundId, UUID paymentId, UUID bookingId, BigDecimal amount, String currency, String reason) {
        this(refundId, paymentId, bookingId, amount, currency, reason, null);
    }
}
