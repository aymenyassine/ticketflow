package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.dto.HoldRequest;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InventoryServiceTest {
    private static final BigDecimal PRICE = new BigDecimal("100.00");
    private static final String KEY = "request-key";

    private final UUID eventId = UUID.randomUUID();
    private final UUID tierId = UUID.randomUUID();
    private final UUID bookingId = UUID.randomUUID();
    private final UUID holdId = UUID.randomUUID();
    private final UUID paymentId = UUID.randomUUID();
    private final HoldRequest request = new HoldRequest(bookingId, tierId, 1);
    private final InventoryCommitRequest confirmation = new InventoryCommitRequest(bookingId, paymentId);

    @Mock private InventoryHoldRepo holds;
    @Mock private TicketTierRepo tiers;
    @Mock private EventRepo events;
    @Mock private Event event;
    @Mock private TicketTier tier;
    @InjectMocks private InventoryService service;

    @Test
    void newHoldSnapshotsThePriceTitleAndQuantity() {
        saleWithCapacity(3, 2);
        when(event.getTitle()).thenReturn("Concert");
        when(tier.getPrice()).thenReturn(PRICE);
        when(holds.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        var result = service.hold(eventId, KEY, new HoldRequest(bookingId, tierId, 2));

        assertThat(result.title()).isEqualTo("Concert");
        assertThat(result.quantity()).isEqualTo(2);
        assertThat(result.eventId()).isEqualTo(eventId);
        assertThat(result.tierId()).isEqualTo(tierId);
        assertThat(result.unitPrice()).isEqualByComparingTo("100.00");
        assertThat(result.total()).isEqualByComparingTo("200.00");
        assertThat(result.expiresAt()).isAfter(Instant.now().plusSeconds(890));
    }

    @Test
    void replayRestoresTheOriginalSnapshotEvenAfterExpiry() {
        when(events.findForInventory(eventId)).thenReturn(Optional.of(event));
        InventoryHold original = holdEndingAt(Instant.now().minusSeconds(1));
        when(holds.findAllByEventIdAndIdempotencyKey(eventId, KEY)).thenReturn(List.of(original));

        var replay = service.hold(eventId, KEY, request);

        assertThat(replay.title()).isEqualTo("Initial title");
        assertThat(replay.expiresAt()).isEqualTo(original.getExpiresAt());
        verifyNoInteractions(tiers);
    }

    @Test
    void rejectsKeyReuseWithDifferentQuantity() {
        when(events.findForInventory(eventId)).thenReturn(Optional.of(event));
        when(holds.findAllByEventIdAndIdempotencyKey(eventId, KEY))
                .thenReturn(List.of(holdEndingAt(Instant.now().plusSeconds(120))));

        assertThatThrownBy(() -> service.hold(eventId, KEY, new HoldRequest(bookingId, tierId, 2)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("different data");
    }

    @Test
    void rejectsUnknownTierOnThisEvent() {
        when(events.findForInventory(eventId)).thenReturn(Optional.of(event));

        assertThatThrownBy(() -> service.hold(eventId, KEY, request))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void rejectsHoldsOnDraftEvents() {
        when(events.findForInventory(eventId)).thenReturn(Optional.of(event));
        when(tiers.findByIdAndEventIdAndActiveTrue(tierId, eventId)).thenReturn(Optional.of(tier));
        when(event.getStatus()).thenReturn(EventStatus.DRAFT);

        assertThatThrownBy(() -> service.hold(eventId, KEY, request))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("not published");
    }

    @Test
    void rejectsHoldsBeforeSalesOpen() {
        publishedTier();
        when(tier.getSalesStart()).thenReturn(Instant.now().plusSeconds(120));

        assertThatThrownBy(() -> service.hold(eventId, KEY, request))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("not started");
    }

    @Test
    void rejectsHoldsAfterSalesClose() {
        publishedTier();
        when(tier.getSalesEnd()).thenReturn(Instant.now().minusSeconds(120));

        assertThatThrownBy(() -> service.hold(eventId, KEY, request))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("closed");
    }

    @Test
    void rejectsQuantityAboveOrderLimit() {
        publishedTier();
        when(tier.getMaxPerOrder()).thenReturn(1);

        assertThatThrownBy(() -> service.hold(eventId, KEY, new HoldRequest(bookingId, tierId, 2)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("maxPerOrder");
    }

    @Test
    void rejectsHoldWhenLastSeatIsAlreadyReserved() {
        saleWithCapacity(1, 1);
        when(holds.reservedQuantity(eq(tierId), any())).thenReturn(1L);

        assertThatThrownBy(() -> service.hold(eventId, KEY, request))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("capacity");
    }

    @Test
    void commitsOnceAndReplaysForIdenticalPayment() {
        InventoryHold hold = lockHold(Instant.now().plusSeconds(120));
        when(holds.findHoldIdByCommitKey(KEY)).thenReturn(Optional.empty(), Optional.of(holdId));

        service.commit(eventId, holdId, KEY, confirmation);
        service.commit(eventId, holdId, KEY, confirmation);

        assertThat(hold.getStatus()).isEqualTo(HoldStatus.COMMITTED);
        assertThat(hold.getPaymentId()).isEqualTo(paymentId);
        verify(holds).flush();
    }

    @Test
    void rejectsExpiredHoldBeforeTheScheduledJobRuns() {
        InventoryHold hold = lockHold(Instant.now().minusSeconds(120));

        assertThatThrownBy(() -> service.commit(eventId, holdId, KEY, confirmation))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("unexpired");
        assertThat(hold.getStatus()).isEqualTo(HoldStatus.HOLD);
    }

    @Test
    void legacyConfirmationCanRecordItsMissingPaymentOnce() {
        InventoryHold hold = lockHold(Instant.now().minusSeconds(120));
        hold.commit(null, Instant.now().minusSeconds(180));

        service.commit(eventId, holdId, KEY, confirmation);

        assertThat(hold.getStatus()).isEqualTo(HoldStatus.COMMITTED);
        assertThat(hold.getPaymentId()).isEqualTo(paymentId);
        assertThatThrownBy(() -> service.commit(eventId, holdId, KEY,
                new InventoryCommitRequest(bookingId, UUID.randomUUID())))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("different or missing payment");
    }

    @Test
    void rejectsDifferentHoldForCommitKey() {
        InventoryHold hold = lockHold(Instant.now().plusSeconds(120));
        when(holds.findHoldIdByCommitKey(KEY)).thenReturn(Optional.of(UUID.randomUUID()));

        assertThatThrownBy(() -> service.commit(eventId, holdId, KEY, confirmation))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("different hold");
        assertThat(hold.getStatus()).isEqualTo(HoldStatus.HOLD);
    }

    @Test
    void rejectsMismatchedBookingAndPayment() {
        InventoryHold hold = lockHold(Instant.now().plusSeconds(120));
        hold.commit(paymentId, Instant.now());

        assertThatThrownBy(() -> service.commit(eventId, holdId, KEY,
                new InventoryCommitRequest(UUID.randomUUID(), paymentId)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("another booking");
        assertThatThrownBy(() -> service.reverseCommit(eventId, holdId,
                new InventoryCommitRequest(bookingId, UUID.randomUUID())))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("different or missing payment");
    }

    @Test
    void repeatedReleaseIsHarmlessAndStopsCommit() {
        InventoryHold hold = lockHold(Instant.now().plusSeconds(120));

        service.release(eventId, holdId);
        service.release(eventId, holdId);

        assertThatThrownBy(() -> service.commit(eventId, holdId, KEY, confirmation))
                .isInstanceOf(BusinessRuleException.class);
        assertThat(hold.getStatus()).isEqualTo(HoldStatus.RELEASED);
    }

    @Test
    void onlyReversalCanRestoreAConfirmedSeatAndReplayDoesNotRecommitIt() {
        InventoryHold hold = lockHold(Instant.now().minusSeconds(120));
        hold.commit(paymentId, Instant.now().minusSeconds(180));

        assertThatThrownBy(() -> service.release(eventId, holdId)).isInstanceOf(BusinessRuleException.class);
        service.reverseCommit(eventId, holdId, confirmation);
        service.reverseCommit(eventId, holdId, confirmation);
        service.commit(eventId, holdId, "new-confirmation-key", confirmation);

        assertThat(hold.getStatus()).isEqualTo(HoldStatus.REVERSED);
    }

    private void publishedTier() {
        when(events.findForInventory(eventId)).thenReturn(Optional.of(event));
        when(tiers.findByIdAndEventIdAndActiveTrue(tierId, eventId)).thenReturn(Optional.of(tier));
        when(event.getStatus()).thenReturn(EventStatus.PUBLISHED);
    }

    private void saleWithCapacity(int capacity, int orderLimit) {
        publishedTier();
        when(tier.getId()).thenReturn(tierId);
        when(tier.getMaxPerOrder()).thenReturn(orderLimit);
        when(tier.getCapacity()).thenReturn(capacity);
    }

    private InventoryHold holdEndingAt(Instant expiry) {
        return new InventoryHold(tierId, eventId, bookingId, KEY, 1, "Initial title", PRICE,
                expiry.minus(15, ChronoUnit.MINUTES), expiry);
    }

    private InventoryHold lockHold(Instant expiry) {
        InventoryHold hold = holdEndingAt(expiry);
        when(events.findForInventory(eventId)).thenReturn(Optional.of(event));
        when(holds.findForUpdate(eventId, holdId)).thenReturn(Optional.of(hold));
        return hold;
    }
}
