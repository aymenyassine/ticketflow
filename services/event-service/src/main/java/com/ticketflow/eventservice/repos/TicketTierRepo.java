package com.ticketflow.eventservice.repos;

import com.ticketflow.eventservice.entities.TicketTier;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TicketTierRepo extends JpaRepository<TicketTier, UUID> {
    List<TicketTier> findByEventIdAndActiveTrueOrderByNameAsc(UUID eventId);

    @Query("select t.event.id from TicketTier t where t.id = :tierId")
    Optional<UUID> findEventIdByTierId(UUID tierId);
}
