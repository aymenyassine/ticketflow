package com.ticketflow.eventservice.repos;

import com.ticketflow.eventservice.entities.HoldStatus;
import com.ticketflow.eventservice.entities.InventoryHold;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface InventoryHoldRepo extends JpaRepository<InventoryHold, UUID> {

    Optional<InventoryHold> findByIdempotencyKeyAndTierId(String idempotencyKey, UUID tierId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from InventoryHold h where h.tierId = :tierId and h.status in :statuses")
    List<InventoryHold> findByTierIdAndStatusInForUpdate(UUID tierId, List<HoldStatus> statuses);

    List<InventoryHold> findByTierIdAndStatusAndExpiresAtBefore(UUID tierId, HoldStatus status, Instant threshold);

    List<InventoryHold> findByStatusAndExpiresAtBefore(HoldStatus status, Instant threshold);
}
