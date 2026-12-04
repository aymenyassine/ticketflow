package com.ticketflow.customerservice.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class RetentionPolicy {
    private final Optional<Duration> duration;

    RetentionPolicy(@Value("${ticketflow.customer.retention:${CUSTOMER_RETENTION:P30D}}") String configured) {
        duration = Optional.of(configured).filter(value -> !value.isBlank()).map(Duration::parse);
        if (duration.filter(value -> value.isZero() || value.isNegative()).isPresent()) {
            throw new IllegalArgumentException("Customer retention must be a positive ISO-8601 duration");
        }
    }

    boolean configured() { return duration.isPresent(); }

    Optional<Instant> cutoff(Instant now) { return duration.map(now::minus); }
}
