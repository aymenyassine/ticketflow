package com.example.booking_service.repos;

import com.example.booking_service.entities.ProcessedPaymentEvent;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProcessedPaymentEventRepo extends JpaRepository<ProcessedPaymentEvent, UUID> {
}
