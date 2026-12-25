package com.example.booking_service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import com.example.booking_service.client.CustomerFeignClient;
import com.example.booking_service.client.EventCatalogueFeignClient;
import com.example.booking_service.client.EventInventoryFeignClient;
import com.example.booking_service.client.ServiceTokenProvider;
import com.example.booking_service.client.dto.CustomerEligibilityView;
import com.example.booking_service.client.dto.EventView;
import com.example.booking_service.client.dto.InventoryCommitRequest;
import com.example.booking_service.client.dto.InventoryHoldRequest;
import com.example.booking_service.client.dto.InventoryHoldView;
import com.example.booking_service.controllers.BookingController;
import com.example.booking_service.dto.CreateBookingRequest;
import com.example.booking_service.entities.Booking;
import com.example.booking_service.entities.BookingStatus;
import com.example.booking_service.entities.HoldReference;
import com.example.booking_service.exceptions.BusinessRuleException;
import com.example.booking_service.repos.BookingRepo;
import com.example.booking_service.repos.HoldReferenceRepo;
import com.example.booking_service.repos.SeatInventoryRepo;
import com.example.booking_service.service.BookingService;
import com.example.booking_service.service.InventoryCompensationService;
import feign.FeignException;
import feign.Request;
import feign.RequestTemplate;
import feign.Response;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.quality.Strictness;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionOperations;

@ExtendWith(MockitoExtension.class)
class BookingTf013Test {
    @Mock BookingRepo bookings;
    @Mock SeatInventoryRepo seats;
    @Mock EventCatalogueFeignClient events;
    @Mock EventInventoryFeignClient inventory;
    @Mock ServiceTokenProvider tokens;
    @Mock CustomerFeignClient customers;

    private BookingService service;
    private BookingController controller;
    private UUID eventId;
    private UUID tierId;

    @BeforeEach
    void setUp() {
        TransactionOperations tx = TransactionOperations.withoutTransaction();
        service = new BookingService(bookings, seats, events, inventory, tokens,
                new InventoryCompensationService(inMemoryReferences(), bookings, inventory, tokens, tx), tx);
        ReflectionTestUtils.setField(service, "distributedInventoryEnabled", true);
        controller = new BookingController(service, customers);
        eventId = UUID.randomUUID();
        tierId = UUID.randomUUID();
    }

    @Test
    void createsBookingFromEventHoldSnapshotAndCommitsPerHoldId() {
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
        verify(inventory).hold(eq(eventId), eq("Bearer service-token"), eq("booking-" + response.id() + "-line-0"),
                any(InventoryHoldRequest.class));
        verifyNoInteractions(seats);

        UUID paymentId = UUID.randomUUID();
        Booking saved = new Booking(response.id(), 7L, eventId, "Concert", 2,
                new BigDecimal("198.00"), "tf013-key", Instant.now().plusSeconds(900));
        saved.addLine(eventId, tierId, holdId, 2, new BigDecimal("99.00"), "Concert", "VIP");
        when(bookings.findById(response.id())).thenReturn(Optional.of(saved));
        when(bookings.saveAndFlush(saved)).thenReturn(saved);

        var confirmed = service.confirm(response.id(), paymentId);

        assertEquals(BookingStatus.CONFIRMED, confirmed.status());
        verify(inventory).commit(eq(eventId), eq(holdId), eq("Bearer service-token"),
                eq("booking-commit-" + response.id() + "-" + paymentId + "-" + holdId),
                eq(new InventoryCommitRequest(response.id(), paymentId)));
    }

    @Test
    void rejectsSuspendedOrIneligibleCustomerWithoutCallingHold() {
        Jwt jwt = mock(Jwt.class);
        when(jwt.getTokenValue()).thenReturn("client-token");
        when(customers.eligibility("Bearer client-token"))
                .thenReturn(new CustomerEligibilityView(7L, false, false));

        assertThrows(BusinessRuleException.class,
                () -> controller.create(jwt, "tf013-suspended",
                        new CreateBookingRequest(null, eventId, tierId, 1, null, null)));

        verifyNoInteractions(inventory, events, bookings);
    }

    @Test
    void conflictFromInventoryHoldDoesNotPersistBooking() {
        stubServiceToken();
        stubPublishedEvent();
        Request req = Request.create(Request.HttpMethod.POST, "/internal/v1/events/" + eventId + "/inventory/holds",
                Collections.emptyMap(), null, StandardCharsets.UTF_8, new RequestTemplate());
        FeignException conflict = FeignException.errorStatus("hold",
                Response.builder().status(409).reason("Conflict").request(req).headers(Collections.emptyMap()).build());
        when(inventory.hold(any(), anyString(), anyString(), any(InventoryHoldRequest.class)))
                .thenThrow(conflict);

        assertThrows(FeignException.Conflict.class,
                () -> service.create(new CreateBookingRequest(null, eventId, tierId, 1, "tf013-conflict", null),
                        7L, true));

        verify(bookings, never()).saveAndFlush(any(Booking.class));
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
    void releasesEventHoldWhenBookingPersistenceFailsAndDoesNotMaskOriginalException() {
        stubServiceToken();
        stubPublishedEvent();
        UUID holdId = UUID.randomUUID();
        when(inventory.hold(any(), anyString(), anyString(), any(InventoryHoldRequest.class)))
                .thenReturn(new InventoryHoldView(holdId, eventId, tierId, "Event", 1,
                        BigDecimal.TEN, BigDecimal.TEN, "MAD", Instant.now().plusSeconds(900)));
        when(bookings.saveAndFlush(any(Booking.class))).thenThrow(new IllegalStateException("database down"));
        doThrow(new RuntimeException("release failed"))
                .when(inventory).release(eventId, holdId, "Bearer service-token");

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> service.create(new CreateBookingRequest(null, eventId, tierId, 1, "tf013-failure", null),
                        7L, true));

        assertEquals("database down", thrown.getMessage());
        verify(inventory).release(eventId, holdId, "Bearer service-token");
    }

    @Test
    void cancelWithDistributedHoldsReleasesInventory() {
        stubServiceToken();
        UUID bookingId = UUID.randomUUID();
        UUID holdId = UUID.randomUUID();
        Booking booking = new Booking(bookingId, 7L, eventId, "Concert", 1,
                new BigDecimal("99.00"), "tf013-cancel", Instant.now().plusSeconds(900));
        booking.addLine(eventId, tierId, holdId, 1, new BigDecimal("99.00"), "Concert", "VIP");
        when(bookings.findByIdAndCustomerId(bookingId, 7L)).thenReturn(Optional.of(booking));
        when(bookings.saveAndFlush(booking)).thenReturn(booking);

        var response = service.cancel(bookingId, 7L, true);

        assertEquals(BookingStatus.CANCELLED, response.status());
        verify(inventory).release(eventId, holdId, "Bearer service-token");
        verifyNoInteractions(seats);
    }

    private static HoldReferenceRepo inMemoryReferences() {
        Map<UUID, HoldReference> rows = new LinkedHashMap<>();
        HoldReferenceRepo repo = mock(HoldReferenceRepo.class, withSettings().strictness(Strictness.LENIENT));
        when(repo.saveAllAndFlush(any())).thenAnswer(invocation -> {
            Iterable<HoldReference> lines = invocation.getArgument(0);
            lines.forEach(line -> rows.put(line.getId(), line));
            return new ArrayList<>(rows.values());
        });
        when(repo.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(repo.findById(any())).thenAnswer(invocation -> Optional.ofNullable(rows.get(invocation.getArgument(0))));
        when(repo.findByBookingIdOrderByLineNo(any())).thenAnswer(invocation -> rows.values().stream()
                .filter(line -> line.getBookingId().equals(invocation.getArgument(0))).toList());
        return repo;
    }

    private void stubServiceToken() {
        when(tokens.authorizationHeader()).thenReturn("Bearer service-token");
    }

    private void stubPublishedEvent() {
        when(events.getPublished(eventId)).thenReturn(new EventView(
                eventId, "Concert", Instant.now().plusSeconds(3600), new BigDecimal("80.00"), 100,
                "PUBLISHED", List.of(new EventView.TierView(
                        tierId, "VIP", new BigDecimal("80.00"), 100, 4,
                        Instant.now().minusSeconds(60), Instant.now().plusSeconds(1800)))));
    }
}
