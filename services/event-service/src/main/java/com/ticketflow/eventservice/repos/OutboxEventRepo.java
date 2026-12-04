package com.ticketflow.eventservice.repos;

import com.ticketflow.eventservice.entities.OutboxEvent;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.Optional;
import java.util.UUID;

public interface OutboxEventRepo extends JpaRepository<OutboxEvent, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<OutboxEvent> findFirstBySentAtIsNullOrderByOccurredAtUtcAscEventIdAsc();
}
