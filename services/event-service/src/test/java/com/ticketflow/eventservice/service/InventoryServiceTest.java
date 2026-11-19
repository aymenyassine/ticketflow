package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.dto.HoldRequest;
import com.ticketflow.eventservice.dto.HoldResponse;
import com.ticketflow.eventservice.entities.*;
import com.ticketflow.eventservice.exceptions.BusinessRuleException;
import com.ticketflow.eventservice.repos.EventRepo;
import com.ticketflow.eventservice.repos.InventoryHoldRepo;
import com.ticketflow.eventservice.repos.TicketTierRepo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.OptimisticLockingFailureException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class InventoryServiceTest {

    @Mock InventoryHoldRepo holdRepo;
    @Mock TicketTierRepo tierRepo;
    @Mock EventRepo eventRepo;

    @InjectMocks InventoryService service;

    private UUID tierId;
    private UUID eventId;
    private UUID bookingId;
    private TicketTier tier;
    private Event event;
    private HoldRequest validRequest;

    @BeforeEach
    void setUp() {
        tierId    = UUID.randomUUID();
        eventId   = UUID.randomUUID();
        bookingId = UUID.randomUUID();

        tier  = mock(TicketTier.class);
        event = mock(Event.class);

        when(tier.getId()).thenReturn(tierId);
        when(tier.getCapacity()).thenReturn(10);
        when(tier.getMaxPerOrder()).thenReturn(5);
        when(tier.getPrice()).thenReturn(new BigDecimal("50.00"));
        when(tier.getSalesStart()).thenReturn(Instant.now().minusSeconds(3600));
        when(tier.getSalesEnd()).thenReturn(Instant.now().plusSeconds(3600));

        when(event.getId()).thenReturn(eventId);
        when(event.getStatus()).thenReturn(EventStatus.PUBLISHED);

        validRequest = new HoldRequest(bookingId, tierId, 2, "key-001");
    }

    // ── hold nominal ────────────────────────────────────────────────────────

    @Test
    void hold_nominal_returnsHoldResponse() {
        when(holdRepo.findByIdempotencyKeyAndTierId("key-001", tierId)).thenReturn(Optional.empty());
        when(tierRepo.findById(tierId)).thenReturn(Optional.of(tier));
        when(tierRepo.findEventIdByTierId(tierId)).thenReturn(Optional.of(eventId));
        when(eventRepo.findById(eventId)).thenReturn(Optional.of(event));
        when(holdRepo.findByTierIdAndStatusInForUpdate(eq(tierId), any())).thenReturn(List.of());
        when(holdRepo.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        HoldResponse response = service.hold(validRequest);

        assertThat(response.tierId()).isEqualTo(tierId);
        assertThat(response.status()).isEqualTo(HoldStatus.HOLD);
        assertThat(response.priceSnapshot()).isEqualByComparingTo("50.00");
    }

    // ── idempotence ──────────────────────────────────────────────────────────

    @Test
    void hold_sameIdempotencyKey_throwsIdempotentHoldException() {
        InventoryHold existing = new InventoryHold(tierId, eventId, bookingId, "key-001",
                2, new BigDecimal("50.00"), Instant.now().plusSeconds(900));
        when(holdRepo.findByIdempotencyKeyAndTierId("key-001", tierId)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.hold(validRequest))
                .isInstanceOf(InventoryService.IdempotentHoldException.class)
                .extracting(e -> ((InventoryService.IdempotentHoldException) e).existing)
                .isEqualTo(existing);
    }

    // ── quantité hors maxPerOrder ────────────────────────────────────────────

    @Test
    void hold_quantityExceedsMaxPerOrder_throwsBusinessRuleException() {
        HoldRequest request = new HoldRequest(bookingId, tierId, 6, "key-002");
        when(holdRepo.findByIdempotencyKeyAndTierId("key-002", tierId)).thenReturn(Optional.empty());
        when(tierRepo.findById(tierId)).thenReturn(Optional.of(tier));
        when(tierRepo.findEventIdByTierId(tierId)).thenReturn(Optional.of(eventId));
        when(eventRepo.findById(eventId)).thenReturn(Optional.of(event));

        assertThatThrownBy(() -> service.hold(request))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("maxPerOrder");
    }

    // ── événement non publié ─────────────────────────────────────────────────

    @Test
    void hold_eventNotPublished_throwsBusinessRuleException() {
        when(event.getStatus()).thenReturn(EventStatus.DRAFT);
        when(holdRepo.findByIdempotencyKeyAndTierId("key-001", tierId)).thenReturn(Optional.empty());
        when(tierRepo.findById(tierId)).thenReturn(Optional.of(tier));
        when(tierRepo.findEventIdByTierId(tierId)).thenReturn(Optional.of(eventId));
        when(eventRepo.findById(eventId)).thenReturn(Optional.of(event));

        assertThatThrownBy(() -> service.hold(validRequest))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not published");
    }

    // ── fenêtre de vente fermée ──────────────────────────────────────────────

    @Test
    void hold_salesClosed_throwsBusinessRuleException() {
        when(tier.getSalesEnd()).thenReturn(Instant.now().minusSeconds(60));
        when(holdRepo.findByIdempotencyKeyAndTierId("key-001", tierId)).thenReturn(Optional.empty());
        when(tierRepo.findById(tierId)).thenReturn(Optional.of(tier));
        when(tierRepo.findEventIdByTierId(tierId)).thenReturn(Optional.of(eventId));
        when(eventRepo.findById(eventId)).thenReturn(Optional.of(event));

        assertThatThrownBy(() -> service.hold(validRequest))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Sales are closed");
    }

    // ── fenêtre pas encore ouverte ───────────────────────────────────────────

    @Test
    void hold_salesNotStarted_throwsBusinessRuleException() {
        when(tier.getSalesStart()).thenReturn(Instant.now().plusSeconds(3600));
        when(holdRepo.findByIdempotencyKeyAndTierId("key-001", tierId)).thenReturn(Optional.empty());
        when(tierRepo.findById(tierId)).thenReturn(Optional.of(tier));
        when(tierRepo.findEventIdByTierId(tierId)).thenReturn(Optional.of(eventId));
        when(eventRepo.findById(eventId)).thenReturn(Optional.of(event));

        assertThatThrownBy(() -> service.hold(validRequest))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Sales have not started");
    }

    // ── capacité insuffisante ────────────────────────────────────────────────

    @Test
    void hold_notEnoughCapacity_throwsBusinessRuleException() {
        when(tier.getCapacity()).thenReturn(2);
        InventoryHold existing = new InventoryHold(tierId, eventId, UUID.randomUUID(), "other",
                2, BigDecimal.TEN, Instant.now().plusSeconds(900));
        when(holdRepo.findByIdempotencyKeyAndTierId("key-001", tierId)).thenReturn(Optional.empty());
        when(tierRepo.findById(tierId)).thenReturn(Optional.of(tier));
        when(tierRepo.findEventIdByTierId(tierId)).thenReturn(Optional.of(eventId));
        when(eventRepo.findById(eventId)).thenReturn(Optional.of(event));
        when(holdRepo.findByTierIdAndStatusInForUpdate(eq(tierId), any())).thenReturn(List.of(existing));

        assertThatThrownBy(() -> service.hold(validRequest))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Not enough capacity");
    }

    // ── dernière place + optimistic lock ────────────────────────────────────

    @Test
    void hold_lastSeat_concurrentHold_optimisticLockThrown() {
        when(tier.getCapacity()).thenReturn(2);
        when(holdRepo.findByIdempotencyKeyAndTierId("key-001", tierId)).thenReturn(Optional.empty());
        when(tierRepo.findById(tierId)).thenReturn(Optional.of(tier));
        when(tierRepo.findEventIdByTierId(tierId)).thenReturn(Optional.of(eventId));
        when(eventRepo.findById(eventId)).thenReturn(Optional.of(event));
        when(holdRepo.findByTierIdAndStatusInForUpdate(eq(tierId), any())).thenReturn(List.of());
        when(holdRepo.saveAndFlush(any())).thenThrow(new OptimisticLockingFailureException("conflict"));

        assertThatThrownBy(() -> service.hold(validRequest))
                .isInstanceOf(OptimisticLockingFailureException.class);
    }

    // ── commit ────────────────────────────────────────────────────────────────

    @Test
    void commit_holdToCommitted() {
        UUID holdId = UUID.randomUUID();
        InventoryHold hold = new InventoryHold(tierId, eventId, bookingId, "key-001",
                2, new BigDecimal("50.00"), Instant.now().plusSeconds(900));
        when(holdRepo.findById(holdId)).thenReturn(Optional.of(hold));

        HoldResponse response = service.commit(holdId);

        assertThat(response.status()).isEqualTo(HoldStatus.COMMITTED);
    }

    @Test
    void commit_alreadyCommitted_throwsIllegalState() {
        UUID holdId = UUID.randomUUID();
        InventoryHold hold = new InventoryHold(tierId, eventId, bookingId, "key-001",
                2, new BigDecimal("50.00"), Instant.now().plusSeconds(900));
        hold.commit();
        when(holdRepo.findById(holdId)).thenReturn(Optional.of(hold));

        assertThatThrownBy(() -> service.commit(holdId))
                .isInstanceOf(IllegalStateException.class);
    }

    // ── release ───────────────────────────────────────────────────────────────

    @Test
    void release_holdToReleased() {
        UUID holdId = UUID.randomUUID();
        InventoryHold hold = new InventoryHold(tierId, eventId, bookingId, "key-001",
                2, new BigDecimal("50.00"), Instant.now().plusSeconds(900));
        when(holdRepo.findById(holdId)).thenReturn(Optional.of(hold));

        HoldResponse response = service.release(holdId);

        assertThat(response.status()).isEqualTo(HoldStatus.RELEASED);
    }

    @Test
    void release_alreadyReleased_throwsIllegalState() {
        UUID holdId = UUID.randomUUID();
        InventoryHold hold = new InventoryHold(tierId, eventId, bookingId, "key-001",
                2, new BigDecimal("50.00"), Instant.now().plusSeconds(900));
        hold.release();
        when(holdRepo.findById(holdId)).thenReturn(Optional.of(hold));

        assertThatThrownBy(() -> service.release(holdId))
                .isInstanceOf(IllegalStateException.class);
    }

    // ── reverseCommit ─────────────────────────────────────────────────────────

    @Test
    void reverseCommit_committedToReleased() {
        UUID holdId = UUID.randomUUID();
        InventoryHold hold = new InventoryHold(tierId, eventId, bookingId, "key-001",
                2, new BigDecimal("50.00"), Instant.now().plusSeconds(900));
        hold.commit();
        when(holdRepo.findById(holdId)).thenReturn(Optional.of(hold));

        HoldResponse response = service.reverseCommit(holdId);

        assertThat(response.status()).isEqualTo(HoldStatus.RELEASED);
    }

    @Test
    void reverseCommit_onHold_throwsBusinessRuleException() {
        UUID holdId = UUID.randomUUID();
        InventoryHold hold = new InventoryHold(tierId, eventId, bookingId, "key-001",
                2, new BigDecimal("50.00"), Instant.now().plusSeconds(900));
        when(holdRepo.findById(holdId)).thenReturn(Optional.of(hold));

        assertThatThrownBy(() -> service.reverseCommit(holdId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("COMMITTED");
    }

    // ── expiration ────────────────────────────────────────────────────────────

    @Test
    void expire_holdToExpired() {
        InventoryHold hold = new InventoryHold(tierId, eventId, bookingId, "key-001",
                2, new BigDecimal("50.00"), Instant.now().minusSeconds(1));

        hold.expire();

        assertThat(hold.getStatus()).isEqualTo(HoldStatus.EXPIRED);
        assertThat(hold.getResolvedAt()).isNotNull();
    }

    @Test
    void expire_onCommitted_throwsIllegalState() {
        InventoryHold hold = new InventoryHold(tierId, eventId, bookingId, "key-001",
                2, new BigDecimal("50.00"), Instant.now().plusSeconds(900));
        hold.commit();

        assertThatThrownBy(hold::expire)
                .isInstanceOf(IllegalStateException.class);
    }
}
