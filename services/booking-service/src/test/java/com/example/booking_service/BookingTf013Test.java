package com.example.booking_service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.example.booking_service.client.EventInventoryFeignClient;
import com.example.booking_service.client.EventCatalogueFeignClient;
import com.example.booking_service.client.ServiceTokenProvider;
import com.example.booking_service.client.dto.InventoryHoldRequest;
import com.example.booking_service.client.dto.InventoryHoldView;
import com.example.booking_service.client.dto.InventoryCommitRequest;
import com.example.booking_service.dto.CreateBookingRequest;
import com.example.booking_service.entities.Booking;
import com.example.booking_service.entities.BookingStatus;
import com.example.booking_service.repos.BookingRepo;
import com.example.booking_service.repos.SeatInventoryRepo;
import com.example.booking_service.service.BookingService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class BookingTf013Test {
    @Mock BookingRepo bookings;
    @Mock SeatInventoryRepo seats;
    @Mock EventCatalogueFeignClient events;
    @Mock EventInventoryFeignClient inventory;
    @Mock ServiceTokenProvider tokens;

    private BookingService service;
    private UUID eventId;
    private UUID tierId;

    @BeforeEach
    void setUp() {
        service = new BookingService(bookings, seats, events, inventory, tokens);
        ReflectionTestUtils.setField(service, "distributedInventoryEnabled", true);
        eventId = UUID.randomUUID();
        tierId = UUID.randomUUID();
    }

    @Test
    void createsBookingFromEventHoldSnapshot() {
        stubServiceToken();
        stubPublishedEvent();
        UUID holdId = UUID.randomUUID();
        when(inventory.hold(eq(eventId), eq("Bearer service-token"), anyString(), any(InventoryHoldRequest.class)))
                .thenAnswer(invocation -> {
                    InventoryHoldRequest request = invocation.getArgument(3);
                    return new InventoryHoldView(holdId, eventId, request.tierId(), "Event snapshot", request.quantity(),
                            new BigDecimal("99.00"), new BigDecimal("198.00"), "MAD",
                            Instant.now().plusSeconds(900));
                });
        when(bookings.saveAndFlush(any(Booking.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var response = service.create(new CreateBookingRequest(null, eventId, tierId, 2, "tf013-key", null),
                7L, true);

        assertEquals(new BigDecimal("198.00"), response.totalPrice());
        assertEquals(holdId, response.lines().getFirst().inventoryHoldId());
        verify(inventory).hold(eq(eventId), eq("Bearer service-token"), eq("tf013-key-line-0"),
                any(InventoryHoldRequest.class));
        verifyNoInteractions(seats);
    }

    @Test
    void releasesEventHoldWhenBookingPersistenceFails() {
        stubServiceToken();
        stubPublishedEvent();
        UUID holdId = UUID.randomUUID();
        when(inventory.hold(any(), anyString(), anyString(), any(InventoryHoldRequest.class)))
                .thenReturn(new InventoryHoldView(holdId, eventId, tierId, "Event", 1,
                        BigDecimal.TEN, BigDecimal.TEN, "MAD", Instant.now().plusSeconds(900)));
        when(bookings.saveAndFlush(any(Booking.class))).thenThrow(new IllegalStateException("database down"));

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> service.create(new CreateBookingRequest(null, eventId, tierId, 1, "tf013-failure", null),
                        7L, true));

        verify(inventory).release(eventId, holdId, "Bearer service-token");
    }

    @Test
    void replaysExistingBookingWithoutCreatingAnotherEventHold() {
        Booking existing = new Booking(UUID.randomUUID(), 7L, eventId, "Concert", 1,
                BigDecimal.TEN, "tf013-idempotent", Instant.now().plusSeconds(900));
        when(bookings.findByIdempotencyKeyAndCustomerId("tf013-idempotent", 7L))
                .thenReturn(Optional.of(existing));

        var response = service.create(new CreateBookingRequest(null, eventId, tierId, 1,
                "tf013-idempotent", null), 7L, true);

        assertEquals(existing.getId(), response.id());
        verify(bookings).findByIdempotencyKeyAndCustomerId("tf013-idempotent", 7L);
        verifyNoInteractions(events, inventory, tokens, seats);
    }

    @Test
    void commitsEventHoldAfterPayment() {
        stubServiceToken();
        UUID bookingId = UUID.randomUUID();
        UUID holdId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        Booking booking = new Booking(bookingId, 7L, eventId, "Concert", 1,
                new BigDecimal("99.00"), "tf013-commit", Instant.now().plusSeconds(900));
        booking.addLine(eventId, tierId, holdId, 1, new BigDecimal("99.00"), "Concert", "VIP");
        when(bookings.findById(bookingId)).thenReturn(Optional.of(booking));
        when(bookings.saveAndFlush(booking)).thenReturn(booking);

        var response = service.confirm(bookingId, paymentId);

        assertEquals(BookingStatus.CONFIRMED, response.status());
        verify(inventory).commit(eq(eventId), eq(holdId), eq("Bearer service-token"),
                eq("booking-commit-" + bookingId + "-" + paymentId),
                eq(new InventoryCommitRequest(bookingId, paymentId)));
        verify(bookings).saveAndFlush(booking);
    }

    private void stubServiceToken() {
        when(tokens.authorizationHeader()).thenReturn("Bearer service-token");
    }

    private void stubPublishedEvent() {
        when(events.getPublished(eventId)).thenReturn(new com.example.booking_service.client.dto.EventView(
                eventId, "Concert", Instant.now().plusSeconds(3600), new BigDecimal("80.00"), 100,
                "PUBLISHED", java.util.List.of(new com.example.booking_service.client.dto.EventView.TierView(
                        tierId, "VIP", new BigDecimal("80.00"), 100, 4,
                        Instant.now().minusSeconds(60), Instant.now().plusSeconds(1800)))));
    }
}
