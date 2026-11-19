package com.ticketflow.eventservice.repos;

import com.ticketflow.eventservice.entities.TicketTier;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TicketTierRepo extends JpaRepository<TicketTier, UUID> {
    List<TicketTier> findByEventIdAndActiveTrueOrderByNameAsc(UUID eventId);
}
