package com.ticketflow.paymentservice.repos;

import com.ticketflow.paymentservice.entities.PaymentAttempt;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface PaymentRepo extends JpaRepository<PaymentAttempt, UUID> {
    Optional<PaymentAttempt> findByIdempotencyKeyAndBookingId(String idempotencyKey, UUID bookingId);
    Optional<PaymentAttempt> findByBookingId(UUID bookingId);
}
