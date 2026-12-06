package com.ticketflow.eventservice.repos;

import com.ticketflow.eventservice.entities.InventoryHold;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface InventoryHoldRepo extends JpaRepository<InventoryHold, UUID> {

    List<InventoryHold> findAllByEventIdAndIdempotencyKey(UUID eventId, String idempotencyKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from InventoryHold h where h.id = :holdId and h.eventId = :eventId")
    Optional<InventoryHold> findForUpdate(UUID eventId, UUID holdId);

    @Query("select h.id from InventoryHold h join h.commitKeys k where k = :key")
    Optional<UUID> findHoldIdByCommitKey(String key);

    @Query("""
            select coalesce(sum(h.quantity), 0) from InventoryHold h where h.tierId = :tierId
            and (h.status = COMMITTED or (h.status = HOLD and h.expiresAt > :now))
            """)
    long reservedQuantity(UUID tierId, Instant now);

    @Query("""
            select h.tierId as tierId, coalesce(sum(h.quantity), 0) as reserved
            from InventoryHold h
            where h.tierId in :tierIds
            and (h.status = COMMITTED or (h.status = HOLD and h.expiresAt > :now))
            group by h.tierId
            """)
    List<TierReservation> reservedByTierIdIn(@Param("tierIds") Collection<UUID> tierIds, @Param("now") Instant now);

    interface TierReservation {
        UUID getTierId();
        long getReserved();
    }

    @Modifying
    @Query("""
            update InventoryHold h set h.status = EXPIRED, h.resolvedAt = :now, h.version = h.version + 1
            where h.status = HOLD and h.expiresAt <= :now
            """)
    int expirePending(Instant now);
}
