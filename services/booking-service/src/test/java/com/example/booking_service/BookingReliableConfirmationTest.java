package com.example.booking_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.booking_service.client.EventCatalogueFeignClient;
import com.example.booking_service.client.EventInventoryFeignClient;
import com.example.booking_service.client.ServiceTokenProvider;
import com.example.booking_service.client.dto.EventView;
import com.example.booking_service.client.dto.InventoryHoldView;
import com.example.booking_service.dto.BookingResponse;
import com.example.booking_service.dto.BookingSummaryResponse;
import com.example.booking_service.dto.CreateBookingRequest;
import com.example.booking_service.entities.Booking;
import com.example.booking_service.entities.BookingStatus;
import com.example.booking_service.entities.HoldState;
import com.example.booking_service.entities.OutboxEvent;
import com.example.booking_service.exceptions.ResourceNotFoundException;
import com.example.booking_service.repos.BookingRepo;
import com.example.booking_service.repos.HoldReferenceRepo;
import com.example.booking_service.repos.OutboxEventRepo;
import com.example.booking_service.repos.ProcessedPaymentEventRepo;
import com.example.booking_service.service.BookingService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest(properties = "ticketflow.booking.distributed-inventory=true")
@ActiveProfiles("test")
class BookingReliableConfirmationTest {

    @Autowired private BookingService bookingService;
    @Autowired private BookingRepo bookings;
    @Autowired private HoldReferenceRepo holdReferences;
    @Autowired private OutboxEventRepo outboxEvents;
    @Autowired private ProcessedPaymentEventRepo processedPaymentEvents;

    @MockitoBean private EventCatalogueFeignClient eventCatalogue;
    @MockitoBean private EventInventoryFeignClient eventInventory;
    @MockitoBean private ServiceTokenProvider tokenProvider;

    @BeforeEach
    void setUp() {
        outboxEvents.deleteAll();
        processedPaymentEvents.deleteAll();
        holdReferences.deleteAll();
        bookings.deleteAll();
        when(tokenProvider.authorizationHeader()).thenReturn("Bearer test-token");
    }

    private BookingResponse createDistributedBooking(UUID eventId, UUID tierId) {
        UUID holdId = UUID.randomUUID();
        Instant future = Instant.now().plus(1, ChronoUnit.DAYS);
        when(eventCatalogue.getPublished(eventId)).thenReturn(new EventView(
                eventId,
                "Concert",
                future,
                BigDecimal.valueOf(50),
                100,
                "PUBLISHED",
                List.of(new EventView.TierView(tierId, "VIP", BigDecimal.valueOf(50), 100, 10, null, null))
        ));
        when(eventInventory.hold(eq(eventId), anyString(), anyString(), any()))
                .thenReturn(new InventoryHoldView(
                        holdId, eventId, tierId, "Concert", 2,
                        BigDecimal.valueOf(50), BigDecimal.valueOf(100), "EUR",
                        Instant.now().plusSeconds(600)));

        return bookingService.create(
                new CreateBookingRequest(42L, eventId, tierId, 2, "idem-" + UUID.randomUUID(), null),
                42L,
                true
        );
    }

    @Test
    void nominalPaymentSucceededCommitsHoldConfirmsAndWritesOutbox() {
        UUID eventId = UUID.randomUUID();
        UUID tierId = UUID.randomUUID();
        BookingResponse created = createDistributedBooking(eventId, tierId);
        UUID paymentEventId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();

        BookingSummaryResponse confirmed = bookingService.confirmFromPayment(
                paymentEventId, "PaymentSucceeded", created.id(), paymentId, correlationId);

        assertThat(confirmed.status()).isEqualTo(BookingStatus.CONFIRMED);
        verify(eventInventory, times(1)).commit(eq(eventId), any(), anyString(), anyString(), any());
        assertThat(processedPaymentEvents.existsById(paymentEventId)).isTrue();
        assertThat(holdReferences.findByBookingIdOrderByLineNo(created.id()))
                .allMatch(ref -> ref.getState() == HoldState.COMMITTED);

        List<OutboxEvent> outbox = outboxEvents.findAll();
        assertThat(outbox).hasSize(1);
        OutboxEvent out = outbox.getFirst();
        assertThat(out.getEventType()).isEqualTo("BookingConfirmed");
        assertThat(out.getAggregateId()).isEqualTo(created.id());
        assertThat(out.getCorrelationId()).isEqualTo(correlationId);
        assertThat(out.getSentAt()).isNull();
    }

    @Test
    void duplicatePaymentEventIdIsIdempotent() {
        UUID eventId = UUID.randomUUID();
        UUID tierId = UUID.randomUUID();
        BookingResponse created = createDistributedBooking(eventId, tierId);
        UUID paymentEventId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();

        bookingService.confirmFromPayment(paymentEventId, "PaymentSucceeded", created.id(), paymentId, correlationId);
        bookingService.confirmFromPayment(paymentEventId, "PaymentSucceeded", created.id(), paymentId, correlationId);

        verify(eventInventory, times(1)).commit(eq(eventId), any(), anyString(), anyString(), any());
        assertThat(outboxEvents.findAll()).hasSize(1);
    }

    @Test
    void latePaymentSucceededAfterExpirationDoesNotConfirmOrEmitOutbox() {
        UUID eventId = UUID.randomUUID();
        UUID tierId = UUID.randomUUID();
        BookingResponse created = createDistributedBooking(eventId, tierId);
        bookingService.expire(created.id());
        outboxEvents.deleteAll();

        UUID paymentEventId = UUID.randomUUID();
        BookingSummaryResponse result = bookingService.confirmFromPayment(
                paymentEventId, "PaymentSucceeded", created.id(), UUID.randomUUID(), UUID.randomUUID());

        assertThat(result.status()).isEqualTo(BookingStatus.EXPIRED);
        assertThat(bookings.findById(created.id()).orElseThrow().getStatus()).isEqualTo(BookingStatus.EXPIRED);
        assertThat(outboxEvents.findAll()).isEmpty();
        assertThat(processedPaymentEvents.existsById(paymentEventId)).isTrue();
    }

    @Test
    void unknownBookingIdThrowsResourceNotFound() {
        UUID missingBookingId = UUID.randomUUID();
        UUID paymentEventId = UUID.randomUUID();

        assertThatThrownBy(() -> bookingService.confirmFromPayment(
                paymentEventId, "PaymentSucceeded", missingBookingId, UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(processedPaymentEvents.existsById(paymentEventId)).isFalse();
        assertThat(outboxEvents.findAll()).isEmpty();
    }

    @Test
    void eventCommitFailureKeepsBookingPendingRecoverableAndRetriesCleanly() {
        UUID eventId = UUID.randomUUID();
        UUID tierId = UUID.randomUUID();
        BookingResponse created = createDistributedBooking(eventId, tierId);
        UUID paymentEventId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();

        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Event down"))
                .doNothing()
                .when(eventInventory).commit(eq(eventId), any(), anyString(), anyString(), any());

        assertThatThrownBy(() -> bookingService.confirmFromPayment(
                paymentEventId, "PaymentSucceeded", created.id(), paymentId, correlationId))
                .isInstanceOf(ResponseStatusException.class);

        Booking pending = bookings.findById(created.id()).orElseThrow();
        assertThat(pending.getStatus()).isEqualTo(BookingStatus.PENDING);
        assertThat(pending.isConfirming()).isTrue();
        assertThat(pending.getConfirmationPaymentId()).isEqualTo(paymentId);
        assertThat(holdReferences.findByBookingIdOrderByLineNo(created.id()))
                .allMatch(ref -> ref.getState() == HoldState.COMMITTING);
        assertThat(outboxEvents.findAll()).isEmpty();
        assertThat(processedPaymentEvents.existsById(paymentEventId)).isFalse();

        // Retry after Event recovers
        BookingSummaryResponse confirmed = bookingService.confirmFromPayment(
                paymentEventId, "PaymentSucceeded", created.id(), paymentId, correlationId);

        assertThat(confirmed.status()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(outboxEvents.findAll()).hasSize(1);
        assertThat(processedPaymentEvents.existsById(paymentEventId)).isTrue();
    }

    @Test
    void paymentFailedCancelsBookingReleasesHoldAndWritesBookingCancelledOutbox() {
        UUID eventId = UUID.randomUUID();
        UUID tierId = UUID.randomUUID();
        BookingResponse created = createDistributedBooking(eventId, tierId);
        UUID paymentEventId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();

        BookingSummaryResponse cancelled = bookingService.cancelFromPaymentFailure(
                paymentEventId, "PaymentFailed", created.id(), paymentId, correlationId);

        assertThat(cancelled.status()).isEqualTo(BookingStatus.CANCELLED);
        verify(eventInventory, times(1)).release(eq(eventId), any(), anyString());
        assertThat(processedPaymentEvents.existsById(paymentEventId)).isTrue();
        List<OutboxEvent> outbox = outboxEvents.findAll();
        assertThat(outbox).hasSize(1);
        assertThat(outbox.getFirst().getEventType()).isEqualTo("BookingCancelled");
        assertThat(outbox.getFirst().getCorrelationId()).isEqualTo(correlationId);
    }
}
