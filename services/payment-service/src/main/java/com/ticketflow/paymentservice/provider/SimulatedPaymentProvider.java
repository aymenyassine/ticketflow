package com.ticketflow.paymentservice.provider;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class SimulatedPaymentProvider implements PaymentProvider {

    public static final String SIMULATED_DECLINE = "SIMULATED_DECLINE";

    @Override
    public ProviderResult execute(
            UUID paymentId,
            UUID bookingId,
            BigDecimal amount,
            String currency,
            String simulatedOutcome) {
        String providerReference = "sim-" + paymentId;
        String outcome = simulatedOutcome == null ? "" : simulatedOutcome.trim().toUpperCase(Locale.ROOT);

        if ("FAIL".equals(outcome) || "FAILED".equals(outcome)) {
            return new ProviderResult(false, providerReference, SIMULATED_DECLINE);
        }
        if ("PENDING".equals(outcome)) {
            return new ProviderResult(false, providerReference, null);
        }
        return new ProviderResult(true, providerReference, null);
    }
}
