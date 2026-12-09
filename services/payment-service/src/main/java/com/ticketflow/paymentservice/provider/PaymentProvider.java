package com.ticketflow.paymentservice.provider;

import java.math.BigDecimal;

public interface PaymentProvider {
    PaymentResult process(String idempotencyKey, BigDecimal amount);
}
