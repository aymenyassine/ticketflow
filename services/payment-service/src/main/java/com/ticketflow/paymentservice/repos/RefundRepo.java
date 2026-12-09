package com.ticketflow.paymentservice.repos;

import com.ticketflow.paymentservice.entities.Refund;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface RefundRepo extends JpaRepository<Refund, UUID> {
    List<Refund> findByPaymentAttemptId(UUID paymentAttemptId);
}
