package com.ticketflow.paymentservice.events;

import java.util.UUID;

public record PaymentFailedEvent(UUID paymentId, UUID bookingId) {
}
