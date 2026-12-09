package com.ticketflow.paymentservice.repos;

import com.ticketflow.paymentservice.entities.PaymentOutboxEvent;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentOutboxRepo extends JpaRepository<PaymentOutboxEvent, UUID> {

    List<PaymentOutboxEvent> findTop50BySentAtIsNullOrderByOccurredAtUtcAscEventIdAsc();

    List<PaymentOutboxEvent> findTop50BySentAtIsNullAndDeadLetteredAtIsNullOrderByOccurredAtUtcAscEventIdAsc();
}
