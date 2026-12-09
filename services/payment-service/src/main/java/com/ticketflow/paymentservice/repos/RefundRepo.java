package com.ticketflow.paymentservice.repos;

import com.ticketflow.paymentservice.entities.Refund;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RefundRepo extends JpaRepository<Refund, UUID> {

    Optional<Refund> findByPaymentAttemptIdAndIdempotencyKey(UUID paymentAttemptId, String idempotencyKey);

    List<Refund> findByPaymentAttemptIdOrderByCreatedAtDesc(UUID paymentAttemptId);
}
