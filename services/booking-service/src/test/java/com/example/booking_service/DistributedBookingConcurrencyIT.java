package com.example.booking_service;

import com.example.booking_service.client.CustomerFeignClient;
import com.example.booking_service.client.EventCatalogueFeignClient;
import com.example.booking_service.client.EventInventoryFeignClient;
import com.example.booking_service.client.ServiceTokenProvider;
import com.example.booking_service.client.dto.CustomerEligibilityView;
import com.example.booking_service.client.dto.CustomerView;
import com.example.booking_service.client.dto.EventView;
import com.example.booking_service.client.dto.InventoryHoldRequest;
import com.example.booking_service.client.dto.InventoryHoldView;
import com.example.booking_service.entities.BookingStatus;
import com.example.booking_service.entities.HoldState;
import com.example.booking_service.repos.BookingRepo;
import com.example.booking_service.repos.HoldReferenceRepo;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import feign.Request;
import feign.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TF-016 + TF-014 — Concurrence et compensation sur le flux distribué
 * (distributed-inventory=true) avec vraie DB MySQL Testcontainers.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("it")
class DistributedBookingConcurrencyIT {

    @Container
    @ServiceConnection
    @SuppressWarnings("resource")
    static final MySQLContainer<?> mysql =
            new MySQLContainer<>("mysql:8.4")
                    .withDatabaseName("booking_dist_it")
                    .withUsername("ticketflow")
                    .withPassword("ticketflow");

    @DynamicPropertySource
    static void enableDistributedInventory(DynamicPropertyRegistry registry) {
        registry.add("ticketflow.booking.distributed-inventory", () -> "true");
    }

    @Autowired MockMvc mvc;
    @Autowired BookingRepo bookingRepo;
    @Autowired HoldReferenceRepo holdReferenceRepo;

    @MockitoBean CustomerFeignClient customers;
    @MockitoBean EventCatalogueFeignClient events;
    @MockitoBean EventInventoryFeignClient inventory;
    @MockitoBean ServiceTokenProvider serviceTokens;

    private UUID eventId;
    private UUID tierId;
    private AtomicInteger remaining;
    private Map<UUID, Integer> activeHolds;

    @BeforeEach
    void setUp() {
        eventId = UUID.randomUUID();
        tierId = UUID.randomUUID();
        remaining = new AtomicInteger(0);
        activeHolds = new ConcurrentHashMap<>();

        when(serviceTokens.authorizationHeader()).thenReturn("Bearer svc-it-token");
        when(customers.eligibility(anyString())).thenReturn(new CustomerEligibilityView(99L, true, true));
        when(customers.me(anyString())).thenReturn(new CustomerView(99L));

        when(events.getPublished(any(UUID.class))).thenAnswer(inv -> {
            UUID id = inv.getArgument(0);
            var tier = new EventView.TierView(tierId, "STANDARD", BigDecimal.valueOf(50), 100, 10, null, null);
            return new EventView(id, "Distributed Event IT", Instant.now().plusSeconds(7200),
                    BigDecimal.valueOf(50), 100, "PUBLISHED", List.of(tier));
        });

        when(inventory.hold(any(UUID.class), anyString(), anyString(), any(InventoryHoldRequest.class)))
                .thenAnswer(inv -> {
                    InventoryHoldRequest req = inv.getArgument(3);
                    synchronized (activeHolds) {
                        if (remaining.get() < req.quantity()) {
                            throw conflictFeign("Not enough seats available");
                        }
                        remaining.addAndGet(-req.quantity());
                        UUID holdId = UUID.randomUUID();
                        activeHolds.put(holdId, req.quantity());
                        return new InventoryHoldView(holdId, inv.getArgument(0), req.tierId(),
                                "Distributed Event IT", req.quantity(), BigDecimal.valueOf(50),
                                BigDecimal.valueOf(50L * req.quantity()), "MAD", Instant.now().plusSeconds(900));
                    }
                });

        doAnswer(inv -> {
            UUID holdId = inv.getArgument(1);
            synchronized (activeHolds) {
                Integer qty = activeHolds.remove(holdId);
                if (qty != null) {
                    remaining.addAndGet(qty);
                }
            }
            return null;
        }).when(inventory).release(any(UUID.class), any(UUID.class), anyString());
    }

    @Test
    void concurrentDistributedHoldsNeverExceedCapacity() throws Exception {
        final int CAPACITY = 3;
        final int THREADS = 8;
        remaining.set(CAPACITY);

        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();

        List<Future<?>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(THREADS)) {
            for (int i = 0; i < THREADS; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    try {
                        ready.countDown();
                        go.await();
                        var res = mvc.perform(post("/api/v1/bookings")
                                        .with(jwt()
                                                .jwt(j -> j.claim("sub", "user-99"))
                                                .authorities(
                                                        new SimpleGrantedAuthority("ROLE_CLIENT"),
                                                        new SimpleGrantedAuthority("SCOPE_customer:self")))
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("""
                                                {"eventId":"%s","tierId":"%s","quantity":1,"idempotencyKey":"dist-cc-%d"}
                                                """.formatted(eventId, tierId, idx)))
                                .andReturn();
                        int status = res.getResponse().getStatus();
                        if (status == 201) successes.incrementAndGet();
                        else if (status == 409) conflicts.incrementAndGet();
                    } catch (Exception e) {
                        conflicts.incrementAndGet();
                    }
                    return null;
                }));
            }
            ready.await();
            go.countDown();
            for (Future<?> f : futures) f.get();
        }

        assertThat(successes.get()).isEqualTo(CAPACITY);
        assertThat(conflicts.get()).isEqualTo(THREADS - CAPACITY);
        assertThat(remaining.get()).isZero();

        var persistedBookings = bookingRepo.findAll().stream()
                .filter(b -> eventId.equals(b.getEventId()))
                .toList();
        assertThat(persistedBookings).hasSize(CAPACITY);

        for (var b : persistedBookings) {
            var refs = holdReferenceRepo.findByBookingIdOrderByLineNo(b.getId());
            assertThat(refs).hasSize(1);
            assertThat(refs.getFirst().getState()).isEqualTo(HoldState.HELD);
        }
    }

    @Test
    void cancelDistributedBookingReleasesHoldAndUpdatesHoldReference() throws Exception {
        remaining.set(5);

        String responseBody = mvc.perform(post("/api/v1/bookings")
                        .with(jwt()
                                .jwt(j -> j.claim("sub", "user-99"))
                                .authorities(
                                        new SimpleGrantedAuthority("ROLE_CLIENT"),
                                        new SimpleGrantedAuthority("SCOPE_customer:self")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"eventId":"%s","tierId":"%s","quantity":2,"idempotencyKey":"dist-cancel-1"}
                                """.formatted(eventId, tierId)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        assertThat(remaining.get()).isEqualTo(3);

        UUID bookingId = UUID.fromString(new ObjectMapper().readTree(responseBody).get("id").asText());

        mvc.perform(post("/api/v1/bookings/{id}/cancel", bookingId)
                        .with(jwt()
                                .jwt(j -> j.claim("sub", "user-99"))
                                .authorities(
                                        new SimpleGrantedAuthority("ROLE_CLIENT"),
                                        new SimpleGrantedAuthority("SCOPE_customer:self"))))
                .andExpect(status().isOk());

        assertThat(remaining.get()).isEqualTo(5);
        assertThat(bookingRepo.findById(bookingId))
                .isPresent()
                .hasValueSatisfying(b -> assertThat(b.getStatus()).isEqualTo(BookingStatus.CANCELLED));
        assertThat(holdReferenceRepo.findByBookingIdOrderByLineNo(bookingId))
                .hasSize(1)
                .allSatisfy(ref -> assertThat(ref.getState()).isEqualTo(HoldState.RELEASED));
    }

    @Test
    void expiredDistributedBookingReleasesHoldIdempotently() throws Exception {
        remaining.set(4);

        String responseBody = mvc.perform(post("/api/v1/bookings")
                        .with(jwt()
                                .jwt(j -> j.claim("sub", "user-99"))
                                .authorities(
                                        new SimpleGrantedAuthority("ROLE_CLIENT"),
                                        new SimpleGrantedAuthority("SCOPE_customer:self")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"eventId":"%s","tierId":"%s","quantity":2,"idempotencyKey":"dist-exp-1"}
                                """.formatted(eventId, tierId)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        assertThat(remaining.get()).isEqualTo(2);

        UUID bookingId = UUID.fromString(new ObjectMapper().readTree(responseBody).get("id").asText());

        mvc.perform(post("/internal/v1/bookings/{id}/expire", bookingId)
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_booking:internal"))))
                .andExpect(status().isOk());

        assertThat(remaining.get()).isEqualTo(4);
        assertThat(bookingRepo.findById(bookingId))
                .isPresent()
                .hasValueSatisfying(b -> assertThat(b.getStatus()).isEqualTo(BookingStatus.EXPIRED));

        // Deuxième expiration → 200 OK idempotent sans double libération
        mvc.perform(post("/internal/v1/bookings/{id}/expire", bookingId)
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_booking:internal"))))
                .andExpect(status().isOk());
        assertThat(remaining.get()).isEqualTo(4);
    }

    private static FeignException.Conflict conflictFeign(String detail) {
        Request req = Request.create(Request.HttpMethod.POST, "/internal/v1/events/holds",
                Map.of(), new byte[0], StandardCharsets.UTF_8, null);
        Response res = Response.builder()
                .status(409)
                .reason("Conflict")
                .request(req)
                .headers(Map.of())
                .body("{\"detail\":\"" + detail + "\"}", StandardCharsets.UTF_8)
                .build();
        return (FeignException.Conflict) FeignException.errorStatus("EventInventoryFeignClient#hold", res);
    }
}
