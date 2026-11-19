package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.dto.HoldRequest;
import com.ticketflow.eventservice.dto.HoldResponse;
import com.ticketflow.eventservice.entities.*;
import com.ticketflow.eventservice.exceptions.BusinessRuleException;
import com.ticketflow.eventservice.exceptions.ResourceNotFoundException;
import com.ticketflow.eventservice.repos.EventRepo;
import com.ticketflow.eventservice.repos.InventoryHoldRepo;
import com.ticketflow.eventservice.repos.TicketTierRepo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
@Transactional
public class InventoryService {

    private static final Duration HOLD_TTL = Duration.ofMinutes(15);

    private final InventoryHoldRepo holds;
    private final TicketTierRepo tiers;
    private final EventRepo events;

    public InventoryService(InventoryHoldRepo holds, TicketTierRepo tiers, EventRepo events) {
        this.holds = holds;
        this.tiers = tiers;
        this.events = events;
    }

    public HoldResponse hold(HoldRequest request) {
        holds.findByIdempotencyKeyAndTierId(request.idempotencyKey(), request.tierId())
                .ifPresent(existing -> { throw new IdempotentHoldException(existing); });

        TicketTier tier = tiers.findById(request.tierId())
                .orElseThrow(() -> new ResourceNotFoundException("TicketTier", request.tierId()));

        UUID eventId = tiers.findEventIdByTierId(tier.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Event for tier", tier.getId()));

        Event event = events.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event", eventId));

        if (event.getStatus() != EventStatus.PUBLISHED)
            throw new BusinessRuleException("Event is not published");

        Instant now = Instant.now();
        if (tier.getSalesStart() != null && now.isBefore(tier.getSalesStart()))
            throw new BusinessRuleException("Sales have not started for this tier");
        if (tier.getSalesEnd() != null && !now.isBefore(tier.getSalesEnd()))
            throw new BusinessRuleException("Sales are closed for this tier");

        if (request.quantity() > tier.getMaxPerOrder())
            throw new BusinessRuleException("Quantity exceeds maxPerOrder limit of " + tier.getMaxPerOrder());

        List<InventoryHold> active = holds.findByTierIdAndStatusInForUpdate(
                tier.getId(), List.of(HoldStatus.HOLD, HoldStatus.COMMITTED));

        int reserved = active.stream()
                .filter(h -> h.getStatus() == HoldStatus.COMMITTED
                        || (h.getStatus() == HoldStatus.HOLD && h.getExpiresAt().isAfter(now)))
                .mapToInt(InventoryHold::getQuantity)
                .sum();

        int available = tier.getCapacity() - reserved;
        if (request.quantity() > available)
            throw new BusinessRuleException("Not enough capacity available");

        InventoryHold hold = new InventoryHold(
                tier.getId(),
                event.getId(),
                request.bookingId(),
                request.idempotencyKey(),
                request.quantity(),
                tier.getPrice(),
                now.plus(HOLD_TTL));

        return HoldResponse.from(holds.saveAndFlush(hold));
    }

    public HoldResponse commit(UUID holdId) {
        InventoryHold hold = findHold(holdId);
        hold.commit();
        return HoldResponse.from(hold);
    }

    public HoldResponse release(UUID holdId) {
        InventoryHold hold = findHold(holdId);
        hold.release();
        return HoldResponse.from(hold);
    }

    public HoldResponse reverseCommit(UUID holdId) {
        InventoryHold hold = findHold(holdId);
        if (hold.getStatus() != HoldStatus.COMMITTED)
            throw new BusinessRuleException("Only a COMMITTED hold can be reversed");
        hold.release();
        return HoldResponse.from(hold);
    }

    private InventoryHold findHold(UUID holdId) {
        return holds.findById(holdId)
                .orElseThrow(() -> new ResourceNotFoundException("InventoryHold", holdId));
    }

    public static class IdempotentHoldException extends RuntimeException {
        public final InventoryHold existing;
        IdempotentHoldException(InventoryHold existing) {
            super("idempotent");
            this.existing = existing;
        }
    }
}
