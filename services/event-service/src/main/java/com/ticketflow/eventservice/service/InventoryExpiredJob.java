package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.entities.HoldStatus;
import com.ticketflow.eventservice.entities.InventoryHold;
import com.ticketflow.eventservice.repos.InventoryHoldRepo;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Component
public class InventoryExpiredJob {

    private final InventoryHoldRepo holds;

    public InventoryExpiredJob(InventoryHoldRepo holds) {
        this.holds = holds;
    }

    @Scheduled(fixedDelay = 60_000)
    @Transactional
    public void expireHolds() {
        List<InventoryHold> expired =
                holds.findByStatusAndExpiresAtBefore(HoldStatus.HOLD, Instant.now());

        for (InventoryHold hold : expired) {
            try {
                hold.expire();
            } catch (OptimisticLockingFailureException ignored) {
                // Another node already processed this hold — skip it.
            }
        }
    }
}
