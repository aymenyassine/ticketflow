package com.ticketflow.eventservice.repos;

import com.ticketflow.eventservice.entities.TicketTier;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TicketTierRepo extends JpaRepository<TicketTier, UUID> {
    List<TicketTier> findByEventIdAndActiveTrueOrderByNameAsc(UUID eventId);

    Optional<TicketTier> findByIdAndEventIdAndActiveTrue(UUID id, UUID eventId);
}
