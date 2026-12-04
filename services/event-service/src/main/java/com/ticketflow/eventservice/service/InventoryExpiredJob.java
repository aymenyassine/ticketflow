package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.repos.InventoryHoldRepo;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Component
public class InventoryExpiredJob {

    private final InventoryHoldRepo holds;

    public InventoryExpiredJob(InventoryHoldRepo holds) {
        this.holds = holds;
    }

    @Scheduled(fixedDelay = 60_000)
    @Transactional
    public void expireHolds() {
        holds.expirePending(Instant.now());
    }
}
