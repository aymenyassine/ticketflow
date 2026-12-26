package com.example.booking_service.repos;

import com.example.booking_service.entities.OutboxEvent;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OutboxEventRepo extends JpaRepository<OutboxEvent, UUID> {

    List<OutboxEvent> findTop50BySentAtIsNullAndDeadLetteredAtIsNullOrderByOccurredAtUtcAscEventIdAsc();
}
