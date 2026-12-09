package com.ticketflow.paymentservice.repos;

import com.ticketflow.paymentservice.entities.ProcessedSagaEvent;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProcessedSagaEventRepo extends JpaRepository<ProcessedSagaEvent, UUID> {
}
