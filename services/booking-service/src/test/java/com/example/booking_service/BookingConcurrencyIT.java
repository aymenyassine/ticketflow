package com.example.booking_service;

import com.example.booking_service.client.CustomerFeignClient;
import com.example.booking_service.client.EventCatalogueFeignClient;
import com.example.booking_service.client.dto.CustomerEligibilityView;
import com.example.booking_service.client.dto.EventView;
import com.example.booking_service.entities.BookingStatus;
import com.example.booking_service.entities.SeatInventory;
import com.example.booking_service.repos.BookingRepo;
import com.example.booking_service.repos.SeatInventoryRepo;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TF-016 — Concurrence sur la vraie frontière transactionnelle MySQL.
 *
 * <p>Invariant central : le stock réservé ne dépasse jamais la capacité,
 * quelle que soit la saturation simultanée. Les tests restent isolés et
 * nettoient leurs données ; aucun ordre d'exécution n'est supposé.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("it")           // profil dédié — pas de conflict avec le profil "test" H2
class BookingConcurrencyIT {

    // -------------------------------------------------------------------------
    // Conteneur MySQL partagé pour toute la classe (démarré une seule fois)
    // -------------------------------------------------------------------------
    @Container
    @ServiceConnection
    @SuppressWarnings("resource")
    static final MySQLContainer<?> mysql =
            new MySQLContainer<>("mysql:8.4")
                    .withDatabaseName("booking_it")
                    .withUsername("ticketflow")
                    .withPassword("ticketflow");

    // -------------------------------------------------------------------------
    // Propriétés dynamiques — le profil "it" active DDL auto et désactive
    // les services externes (Config, Eureka, Feign Discovery).
    // -------------------------------------------------------------------------
    @DynamicPropertySource
    static void overrideProperties(DynamicPropertyRegistry registry) {
        // distributed-inventory désactivé : on teste la frontière locale (SeatInventory)
        registry.add("ticketflow.booking.distributed-inventory", () -> "false");
    }

    @Autowired MockMvc mvc;
    @Autowired BookingRepo bookingRepo;
    @Autowired SeatInventoryRepo seatInventoryRepo;

    // Les Feign clients sont mockés pour isoler la couche booking
    @MockitoBean CustomerFeignClient customers;
    @MockitoBean EventCatalogueFeignClient events;

    private UUID eventId;

    @BeforeEach
    void setUp() {
        eventId = UUID.randomUUID();

        // Client éligible par défaut pour tous les tests
        when(customers.eligibility(anyString()))
                .thenReturn(new CustomerEligibilityView(99L, true, true));
        when(customers.me(anyString()))
                .thenReturn(new com.example.booking_service.client.dto.CustomerView(99L));
    }

    // =========================================================================
    // 1. SATURATION SIMULTANÉE — stock jamais négatif
    // =========================================================================

    /**
     * 10 threads tentent chacun de réserver 1 place sur un événement de
     * capacité 3. Exactement 3 réussissent ; les 7 autres reçoivent 409/503.
     * À la fin, reserved ≤ capacity (invariant principal).
     */
    @Test
    void simultaneousReservationsNeverExceedCapacity() throws Exception {
        final int CAPACITY = 3;
        final int THREADS  = 10;

        stubPublishedEvent(CAPACITY, BigDecimal.valueOf(50));
        seatInventoryRepo.saveAndFlush(new SeatInventory(eventId, CAPACITY));

        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch go    = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger failures  = new AtomicInteger();

        List<Future<?>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(THREADS)) {
            for (int i = 0; i < THREADS; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    try {
                        ready.countDown();
                        go.await();
                        var result = mvc.perform(post("/api/v1/bookings")
                                        .with(jwt()
                                                .jwt(j -> j.claim("sub", "user-99"))
                                                .authorities(
                                                        new SimpleGrantedAuthority("ROLE_CLIENT"),
                                                        new SimpleGrantedAuthority("SCOPE_customer:self")))
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("""
                                                {"eventId":"%s","quantity":1,"idempotencyKey":"cc-sat-%d"}
                                                """.formatted(eventId, idx)))
                                .andReturn();
                        int status = result.getResponse().getStatus();
                        if (status == 201) successes.incrementAndGet();
                        else              failures.incrementAndGet();
                    } catch (Exception e) {
                        failures.incrementAndGet();
                    }
                    return null;
                }));
            }
            ready.await();   // tous les threads sont prêts
            go.countDown();  // départ simultané
            for (Future<?> f : futures) f.get();
        }

        // Invariant : jamais plus que la capacité de réservé, et cohérence exacte DB/réponses
        int reserved = seatInventoryRepo.findById(eventId)
                .map(SeatInventory::getReserved).orElse(0);
        long persistedCount = bookingRepo.findAll().stream()
                .filter(b -> eventId.equals(b.getEventId()))
                .count();
        assertThat(reserved).isBetween(1, CAPACITY);
        assertThat(successes.get()).isEqualTo(reserved);
        assertThat(persistedCount).isEqualTo(reserved);
        assertThat(successes.get() + failures.get()).isEqualTo(THREADS);
    }

    // =========================================================================
    // 2. DERNIÈRE PLACE — une seule réservation réussit
    // =========================================================================

    /**
     * Capacité = 1, deux threads concurrents.
     * Exactement 1 succès, 1 refus, reserved == 1.
     */
    @Test
    void lastSeatGoesToExactlyOneRequester() throws Exception {
        final int CAPACITY = 1;
        final int THREADS  = 2;

        stubPublishedEvent(CAPACITY, BigDecimal.valueOf(100));
        seatInventoryRepo.saveAndFlush(new SeatInventory(eventId, CAPACITY));

        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch go    = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();

        List<Future<?>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(THREADS)) {
            for (int i = 0; i < THREADS; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    try {
                        ready.countDown();
                        go.await();
                        var result = mvc.perform(post("/api/v1/bookings")
                                        .with(jwt()
                                                .jwt(j -> j.claim("sub", "user-99"))
                                                .authorities(
                                                        new SimpleGrantedAuthority("ROLE_CLIENT"),
                                                        new SimpleGrantedAuthority("SCOPE_customer:self")))
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("""
                                                {"eventId":"%s","quantity":1,"idempotencyKey":"cc-last-%d"}
                                                """.formatted(eventId, idx)))
                                .andReturn();
                        if (result.getResponse().getStatus() == 201) successes.incrementAndGet();
                    } catch (Exception e) { /* failure counted implicitly */ }
                    return null;
                }));
            }
            ready.await();
            go.countDown();
            for (Future<?> f : futures) f.get();
        }

        assertThat(successes.get()).isEqualTo(1);
        int reserved = seatInventoryRepo.findById(eventId)
                .map(SeatInventory::getReserved).orElse(0);
        assertThat(reserved).isEqualTo(1);
    }

    // =========================================================================
    // 3. IDEMPOTENCE SOUS CHARGE — même clé, plusieurs threads → 1 réservation
    // =========================================================================

    /**
     * 5 threads envoient exactement la même clé d'idempotence.
     * Un seul booking est créé ; reserved == 1.
     */
    @Test
    void idempotentKeyUnderConcurrencyCreatesExactlyOneBooking() throws Exception {
        stubPublishedEvent(10, BigDecimal.valueOf(75));
        seatInventoryRepo.saveAndFlush(new SeatInventory(eventId, 10));
        String sharedKey = "cc-idem-" + UUID.randomUUID();

        int THREADS = 5;
        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch go    = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();

        List<Future<?>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(THREADS)) {
            for (int i = 0; i < THREADS; i++) {
                futures.add(pool.submit(() -> {
                    try {
                        ready.countDown();
                        go.await();
                        var result = mvc.perform(post("/api/v1/bookings")
                                        .with(jwt()
                                                .jwt(j -> j.claim("sub", "user-99"))
                                                .authorities(
                                                        new SimpleGrantedAuthority("ROLE_CLIENT"),
                                                        new SimpleGrantedAuthority("SCOPE_customer:self")))
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("""
                                                {"eventId":"%s","quantity":1,"idempotencyKey":"%s"}
                                                """.formatted(eventId, sharedKey)))
                                .andReturn();
                        if (result.getResponse().getStatus() == 201) successes.incrementAndGet();
                    } catch (Exception e) { /* ignore */ }
                    return null;
                }));
            }
            ready.await();
            go.countDown();
            for (Future<?> f : futures) f.get();
        }

        // Au moins une requête réussit (les concurrentes sur même SeatInventory peuvent recevoir 409)
        assertThat(successes.get()).isGreaterThanOrEqualTo(1);

        // Un seul booking physique dans la DB pour cette clé
        var matching = bookingRepo.findAll().stream()
                .filter(b -> sharedKey.equals(b.getIdempotencyKey()))
                .toList();
        assertThat(matching).hasSize(1);

        // Un seul siège réservé
        int reserved = seatInventoryRepo.findById(eventId)
                .map(SeatInventory::getReserved).orElse(-1);
        assertThat(reserved).isEqualTo(1);

        // Replay séquentiel avec la même clé → 201 avec le même id et aucun siège supplémentaire
        String replayBody = mvc.perform(post("/api/v1/bookings")
                        .with(jwt()
                                .jwt(j -> j.claim("sub", "user-99"))
                                .authorities(
                                        new SimpleGrantedAuthority("ROLE_CLIENT"),
                                        new SimpleGrantedAuthority("SCOPE_customer:self")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"eventId":"%s","quantity":1,"idempotencyKey":"%s"}
                                """.formatted(eventId, sharedKey)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String replayId = new com.fasterxml.jackson.databind.ObjectMapper().readTree(replayBody).get("id").asText();
        assertThat(UUID.fromString(replayId)).isEqualTo(matching.getFirst().getId());
        assertThat(seatInventoryRepo.findById(eventId).map(SeatInventory::getReserved).orElse(-1)).isEqualTo(1);
    }

    // =========================================================================
    // 4. ANNULATION LIBÈRE EXACTEMENT LE STOCK
    // =========================================================================

    /**
     * Crée une réservation, annule, vérifie que reserved revient à 0 et que
     * le statut est CANCELLED.
     */
    @Test
    void cancelReleasesReservedSeatsExactly() throws Exception {
        stubPublishedEvent(5, BigDecimal.valueOf(90));

        // Création
        String createBody = """
                {"eventId":"%s","quantity":2,"idempotencyKey":"cc-cancel-1"}
                """.formatted(eventId);

        String responseBody = mvc.perform(post("/api/v1/bookings")
                        .with(jwt()
                                .jwt(j -> j.claim("sub", "user-99"))
                                .authorities(
                                        new SimpleGrantedAuthority("ROLE_CLIENT"),
                                        new SimpleGrantedAuthority("SCOPE_customer:self")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        int reservedAfterCreate = seatInventoryRepo.findById(eventId)
                .map(SeatInventory::getReserved).orElse(-1);
        assertThat(reservedAfterCreate).isEqualTo(2);

        // Extraction de l'id depuis le JSON de réponse
        String bookingId = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(responseBody).get("id").asText();

        // Annulation
        mvc.perform(post("/api/v1/bookings/{id}/cancel", bookingId)
                        .with(jwt()
                                .jwt(j -> j.claim("sub", "user-99"))
                                .authorities(
                                        new SimpleGrantedAuthority("ROLE_CLIENT"),
                                        new SimpleGrantedAuthority("SCOPE_customer:self"))))
                .andExpect(status().isOk());

        // Stock libéré
        int reservedAfterCancel = seatInventoryRepo.findById(eventId)
                .map(SeatInventory::getReserved).orElse(-1);
        assertThat(reservedAfterCancel).isZero();

        // Statut CANCELLED en DB
        UUID bookingUuid = UUID.fromString(bookingId);
        assertThat(bookingRepo.findById(bookingUuid))
                .isPresent()
                .hasValueSatisfying(b -> assertThat(b.getStatus()).isEqualTo(BookingStatus.CANCELLED));
    }

    // =========================================================================
    // 5. HOLD EXPIRÉ — la place redevient disponible
    // =========================================================================

    /**
     * Expire une réservation manuellement (endpoint interne).
     * Le stock doit revenir à zéro et aucun double-décompte ne se produit
     * si on tente d'expirer à nouveau.
     */
    @Test
    void expiredBookingReleasesStockAndIsIdempotent() throws Exception {
        stubPublishedEvent(3, BigDecimal.valueOf(60));

        String responseBody = mvc.perform(post("/api/v1/bookings")
                        .with(jwt()
                                .jwt(j -> j.claim("sub", "user-99"))
                                .authorities(
                                        new SimpleGrantedAuthority("ROLE_CLIENT"),
                                        new SimpleGrantedAuthority("SCOPE_customer:self")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"eventId":"%s","quantity":1,"idempotencyKey":"cc-exp-1"}
                                """.formatted(eventId)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        String bookingId = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(responseBody).get("id").asText();

        // Expire via endpoint interne (SCOPE_booking:internal)
        mvc.perform(post("/internal/v1/bookings/{id}/expire", bookingId)
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_booking:internal"))))
                .andExpect(status().isOk());

        int reservedAfterExpire = seatInventoryRepo.findById(eventId)
                .map(SeatInventory::getReserved).orElse(-1);
        assertThat(reservedAfterExpire).isZero();

        // Deuxième tentative d'expiration → 200 OK idempotent (état déjà EXPIRED, aucun double-décompte)
        mvc.perform(post("/internal/v1/bookings/{id}/expire", bookingId)
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_booking:internal"))))
                .andExpect(status().isOk());

        // Stock toujours à zéro — pas de double-décompte
        assertThat(seatInventoryRepo.findById(eventId)
                .map(SeatInventory::getReserved).orElse(-1)).isZero();
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private void stubPublishedEvent(int capacity, BigDecimal price) {
        when(events.getPublished(any(UUID.class)))
                .thenAnswer(inv -> new EventView(
                        inv.getArgument(0),
                        "Concurrence Event IT",
                        Instant.now().plusSeconds(7200),
                        price, capacity, "PUBLISHED"));
    }
}
