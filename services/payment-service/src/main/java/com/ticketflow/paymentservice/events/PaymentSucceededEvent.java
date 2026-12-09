package com.ticketflow.paymentservice.events;

import java.util.UUID;

public record PaymentSucceededEvent(UUID paymentId, UUID bookingId) {
}
