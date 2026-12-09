package com.ticketflow.paymentservice.provider;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;

@Component
public class SimulatedPaymentProvider implements PaymentProvider {

    @Override
    public PaymentResult process(String idempotencyKey, BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0)
            return PaymentResult.failed("Invalid amount");
        // Simulate: amounts ending in .99 are declined
        if (amount.scale() >= 2 && amount.remainder(BigDecimal.ONE).compareTo(new BigDecimal("0.99")) == 0)
            return PaymentResult.failed("Simulated decline");
        return PaymentResult.ok();
    }
}
