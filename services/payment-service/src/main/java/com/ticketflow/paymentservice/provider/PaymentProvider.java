package com.ticketflow.paymentservice.provider;

import java.math.BigDecimal;
import java.util.UUID;

public interface PaymentProvider {

    ProviderResult execute(
            UUID paymentId,
            UUID bookingId,
            BigDecimal amount,
            String currency,
            String simulatedOutcome);

    record ProviderResult(boolean succeeded, String providerReference, String failureReason) {
    }
}
