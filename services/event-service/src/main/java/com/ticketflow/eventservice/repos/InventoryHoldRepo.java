package com.ticketflow.eventservice.repos;

import com.ticketflow.eventservice.entities.HoldStatus;
import com.ticketflow.eventservice.entities.InventoryHold;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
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

    @Modifying
    @Query("""
            update InventoryHold h set h.status = EXPIRED, h.resolvedAt = :now, h.version = h.version + 1
            where h.status = HOLD and h.expiresAt <= :now
            """)
    int expirePending(Instant now);
}
