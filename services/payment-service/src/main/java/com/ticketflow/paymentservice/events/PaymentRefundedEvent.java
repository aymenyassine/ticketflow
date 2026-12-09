package com.ticketflow.paymentservice.events;

import java.math.BigDecimal;
import java.util.UUID;

public record PaymentRefundedEvent(
        UUID refundId,
        UUID paymentId,
        UUID bookingId,
        BigDecimal amount,
        String currency,
        String reason) {
}
