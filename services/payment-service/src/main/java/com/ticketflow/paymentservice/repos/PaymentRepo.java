package com.ticketflow.paymentservice.repos;

import com.ticketflow.paymentservice.entities.PaymentAttempt;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentRepo extends JpaRepository<PaymentAttempt, UUID> {

    Optional<PaymentAttempt> findByBookingIdAndIdempotencyKey(UUID bookingId, String idempotencyKey);

    Optional<PaymentAttempt> findByIdAndCustomerId(UUID id, Long customerId);

    List<PaymentAttempt> findByBookingIdOrderByCreatedAtDesc(UUID bookingId);

    List<PaymentAttempt> findByCustomerIdOrderByCreatedAtDesc(Long customerId);
}
