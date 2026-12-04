package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.dto.HoldRequest;
import com.ticketflow.eventservice.dto.HoldResponse;
import com.ticketflow.eventservice.dto.InventoryCommitRequest;
import com.ticketflow.eventservice.entities.Event;
import com.ticketflow.eventservice.entities.EventStatus;
import com.ticketflow.eventservice.entities.HoldStatus;
import com.ticketflow.eventservice.entities.InventoryHold;
import com.ticketflow.eventservice.entities.TicketTier;
import com.ticketflow.eventservice.exceptions.BusinessRuleException;
import com.ticketflow.eventservice.exceptions.ResourceNotFoundException;
import com.ticketflow.eventservice.repos.EventRepo;
import com.ticketflow.eventservice.repos.InventoryHoldRepo;
import com.ticketflow.eventservice.repos.TicketTierRepo;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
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

    public HoldResponse hold(UUID eventId, String key, HoldRequest request) {
        Event event = lockEvent(eventId);
        var previous = holds.findAllByEventIdAndIdempotencyKey(eventId, key);
        if (!previous.isEmpty()) {
            InventoryHold original = previous.getFirst();
            if (previous.size() != 1 || !original.getTierId().equals(request.tierId())
                    || !original.getBookingId().equals(request.bookingId())
                    || original.getQuantity() != request.quantity()) {
                throw new BusinessRuleException("Hold idempotency key was already used with different data");
            }
            return HoldResponse.from(original);
        }

        TicketTier tier = tiers.findByIdAndEventIdAndActiveTrue(request.tierId(), eventId)
                .orElseThrow(() -> new ResourceNotFoundException("TicketTier", request.tierId()));
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        validateSale(event, tier, request.quantity(), now);

        long reserved = holds.reservedQuantity(tier.getId(), now);
        if (request.quantity() > tier.getCapacity() - reserved) {
            throw new BusinessRuleException("Not enough capacity available");
        }

        InventoryHold hold = new InventoryHold(tier.getId(), eventId, request.bookingId(),
                key, request.quantity(), event.getTitle(), tier.getPrice(), now, now.plus(HOLD_TTL));
        return HoldResponse.from(holds.save(hold));
    }

    private void validateSale(Event event, TicketTier tier, int quantity, Instant now) {
        if (event.getStatus() != EventStatus.PUBLISHED) {
            throw new BusinessRuleException("Event is not published");
        }
        if (tier.getSalesStart() != null && now.isBefore(tier.getSalesStart())) {
            throw new BusinessRuleException("Sales have not started for this tier");
        }
        if (tier.getSalesEnd() != null && !now.isBefore(tier.getSalesEnd())) {
            throw new BusinessRuleException("Sales are closed for this tier");
        }
        if (quantity > tier.getMaxPerOrder()) {
            throw new BusinessRuleException("Quantity exceeds maxPerOrder limit of " + tier.getMaxPerOrder());
        }
    }

    public void commit(UUID eventId, UUID holdId, String key, InventoryCommitRequest request) {
        InventoryHold hold = lockHold(eventId, holdId);
        requireBooking(hold, request.bookingId());
        var previous = holds.findHoldIdByCommitKey(key);
        if (previous.isPresent() && !previous.get().equals(holdId)) {
            throw reusedCommitKey();
        }

        Instant now = Instant.now();
        if (hold.getStatus() == HoldStatus.HOLD && hold.getExpiresAt().isAfter(now)) {
            hold.commit(request.paymentId(), now);
        } else if (hold.getStatus() == HoldStatus.COMMITTED && hold.getPaymentId() == null) {
            // V3 stored the booking but had no payment field. The first valid Booking replay fills it.
            hold.recordLegacyPayment(request.paymentId());
        } else if (hold.getStatus() == HoldStatus.COMMITTED || hold.getStatus() == HoldStatus.REVERSED) {
            requirePayment(hold, request.paymentId());
        } else {
            throw new BusinessRuleException("Only an unexpired hold can be committed");
        }

        if (previous.isEmpty()) {
            hold.registerCommitKey(key);
            try {
                holds.flush();
            } catch (DataIntegrityViolationException ex) {
                // A transaction for another event may have registered this key concurrently.
                throw reusedCommitKey();
            }
        }
    }

    public void release(UUID eventId, UUID holdId) {
        InventoryHold hold = lockHold(eventId, holdId);
        switch (hold.getStatus()) {
            case RELEASED, EXPIRED -> { }
            case HOLD -> hold.release(Instant.now());
            default -> throw new BusinessRuleException("A committed hold requires a reversal");
        }
    }

    public void reverseCommit(UUID eventId, UUID holdId, InventoryCommitRequest request) {
        InventoryHold hold = lockHold(eventId, holdId);
        requireBooking(hold, request.bookingId());
        if (hold.getStatus() != HoldStatus.COMMITTED && hold.getStatus() != HoldStatus.REVERSED) {
            throw new BusinessRuleException("Only a committed hold can be reversed");
        }
        requirePayment(hold, request.paymentId());
        if (hold.getStatus() == HoldStatus.COMMITTED) {
            hold.reverseCommit(Instant.now());
        }
    }

    private Event lockEvent(UUID eventId) {
        // The event row exists even when no seats have been held. Take this lock before any inventory read.
        return events.findForInventory(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event", eventId));
    }

    private InventoryHold lockHold(UUID eventId, UUID holdId) {
        lockEvent(eventId);
        return holds.findForUpdate(eventId, holdId)
                .orElseThrow(() -> new ResourceNotFoundException("InventoryHold", holdId));
    }

    private void requireBooking(InventoryHold hold, UUID bookingId) {
        if (!bookingId.equals(hold.getBookingId())) {
            throw new BusinessRuleException("The hold belongs to another booking");
        }
    }

    private void requirePayment(InventoryHold hold, UUID paymentId) {
        if (!paymentId.equals(hold.getPaymentId())) {
            throw new BusinessRuleException("The hold has a different or missing payment");
        }
    }

    private BusinessRuleException reusedCommitKey() {
        return new BusinessRuleException("Commit idempotency key was already used for a different hold");
    }
}
