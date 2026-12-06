package com.ticketflow.eventservice.repos;

import com.ticketflow.eventservice.entities.TicketTier;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TicketTierRepo extends JpaRepository<TicketTier, UUID> {

    /**
     * Explicit JPQL: Spring Data's derived query on "eventId" does not resolve
     * against the lazy event association, so the join path is spelled out.
     */
    @Query("select t from TicketTier t where t.event.id = :eventId and t.active = true order by t.name asc")
    List<TicketTier> findActiveByEventId(@Param("eventId") UUID eventId);

    /** Stock rows for a page of events, grouped by their owning event. */
    @Query("select t.event.id as eventId, t.id as tierId, t.capacity as capacity "
            + "from TicketTier t where t.event.id in :eventIds and t.active = true")
    List<ActiveTierRow> findActiveTierRowsByEventIds(@Param("eventIds") Collection<UUID> eventIds);

    interface ActiveTierRow {
        UUID getEventId();
        UUID getTierId();
        int getCapacity();
    }

    Optional<TicketTier> findByIdAndEventIdAndActiveTrue(UUID id, UUID eventId);
}
