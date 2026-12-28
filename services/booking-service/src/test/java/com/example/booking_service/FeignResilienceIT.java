package com.example.booking_service;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.AfterAll;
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
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TF-016 — Résilience Feign avec vraie DB MySQL (Testcontainers).
 *
 * <p>Vérifie : timeout → 503, 4xx non comptés par le CB, CB ouverture/fermeture,
 * fail-fast quand OPEN, reprise après open state.
 *
 * <p>Cette classe reprend les scénarios de {@link BookingResilienceTest} mais
 * s'exécute sur MySQL réel (profil "it") afin de valider que la résilience
 * fonctionne à travers la vraie frontière transactionnelle.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("it")
class FeignResilienceIT {

    private static final String CB_EVENT       = "EventCatalogueFeignClientgetPublishedUUID";
    private static final String CB_ELIGIBILITY = "CustomerFeignClienteligibilityString";

    // -------------------------------------------------------------------------
    // MySQL Testcontainer
    // -------------------------------------------------------------------------
    @Container
    @ServiceConnection
    @SuppressWarnings("resource")
    static final MySQLContainer<?> mysql =
            new MySQLContainer<>("mysql:8.4")
                    .withDatabaseName("booking_it_resilience")
                    .withUsername("ticketflow")
                    .withPassword("ticketflow");

    // -------------------------------------------------------------------------
    // Stubs HTTP légers (même technique que BookingResilienceTest)
    // -------------------------------------------------------------------------
    private static HttpServer customerServer;
    private static HttpServer eventServer;

    private static final AtomicInteger customerStatus = new AtomicInteger(200);
    private static final AtomicInteger eventStatus    = new AtomicInteger(200);
    private static final AtomicLong    eventDelayMs   = new AtomicLong(0);
    private static final AtomicInteger eventHits      = new AtomicInteger(0);

    @Autowired MockMvc mvc;
    @Autowired CircuitBreakerRegistry circuitBreakerRegistry;

    @DynamicPropertySource
    static void registerAll(DynamicPropertyRegistry registry) throws IOException {
        // ---- stubs HTTP ----
        customerServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        customerServer.createContext("/", exchange -> {
            int code = customerStatus.get();
            String body = code == 200
                    ? """
                      {"customerId":77,"active":true,"bookingAllowed":true}
                      """
                    : """
                      {"detail":"upstream customer error"}
                      """;
            respond(exchange, code, body);
        });
        customerServer.start();

        eventServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        eventServer.createContext("/", exchange -> {
            eventHits.incrementAndGet();
            long delay = eventDelayMs.get();
            if (delay > 0) {
                try { Thread.sleep(delay); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            int code = eventStatus.get();
            String path = exchange.getRequestURI().getPath();
            String id   = path.substring(path.lastIndexOf('/') + 1);
            String body = code == 200
                    ? """
                      {"id":"%s","title":"IT Event","startsAt":"%s","price":80.00,"capacity":50,"status":"PUBLISHED","tiers":[]}
                      """.formatted(id, Instant.now().plusSeconds(3600))
                    : """
                      {"detail":"event error"}
                      """;
            respond(exchange, code, body);
        });
        eventServer.start();

        // ---- service discovery (simple client, pas Eureka) ----
        registry.add("spring.cloud.discovery.enabled", () -> true);
        registry.add("spring.cloud.discovery.client.simple.instances.customer-service[0].uri",
                () -> "http://127.0.0.1:" + customerServer.getAddress().getPort());
        registry.add("spring.cloud.discovery.client.simple.instances.event-service[0].uri",
                () -> "http://127.0.0.1:" + eventServer.getAddress().getPort());

        // ---- Feign timeouts courts pour les tests ----
        registry.add("spring.cloud.openfeign.client.config.default.connect-timeout", () -> 1000);
        registry.add("spring.cloud.openfeign.client.config.default.read-timeout",    () -> 2000);

        // ---- CB aggressif pour déclencher l'ouverture rapidement ----
        registry.add("resilience4j.circuitbreaker.configs.default.slidingWindowSize",                      () -> 4);
        registry.add("resilience4j.circuitbreaker.configs.default.minimumNumberOfCalls",                   () -> 3);
        registry.add("resilience4j.circuitbreaker.configs.default.failureRateThreshold",                   () -> 50);
        registry.add("resilience4j.circuitbreaker.configs.default.waitDurationInOpenState",                () -> "300ms");
        registry.add("resilience4j.circuitbreaker.configs.default.permittedNumberOfCallsInHalfOpenState",  () -> 1);
        registry.add("resilience4j.timelimiter.configs.default.timeoutDuration",                           () -> "400ms");

        // ---- distributed inventory off (on teste la couche booking seule) ----
        registry.add("ticketflow.booking.distributed-inventory", () -> "false");
    }

    @AfterAll
    static void stopStubServers() {
        if (customerServer != null) customerServer.stop(0);
        if (eventServer    != null) eventServer.stop(0);
    }

    @BeforeEach
    void resetState() {
        customerStatus.set(200);
        eventStatus.set(200);
        eventDelayMs.set(0);
        eventHits.set(0);
        circuitBreakerRegistry.circuitBreaker(CB_EVENT).reset();
        circuitBreakerRegistry.circuitBreaker(CB_ELIGIBILITY).reset();
    }

    // =========================================================================
    // 1. TIMEOUT EVENT SERVICE → 503 sans fuite de détails internes
    // =========================================================================

    @Test
    void returns503WhenEventServiceTimesOut() throws Exception {
        eventDelayMs.set(800);  // dépasse le timelimiter de 400 ms

        performBooking(UUID.randomUUID())
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("Customer or Event service is unavailable"));
    }

    // =========================================================================
    // 2. 404 EVENT → non compté par le circuit breaker
    // =========================================================================

    @Test
    void notFoundResponsesDoNotTripCircuitBreaker() throws Exception {
        eventStatus.set(404);

        for (int i = 0; i < 4; i++) {
            performBooking(UUID.randomUUID()).andExpect(status().isNotFound());
        }

        assertThat(circuitBreakerRegistry.circuitBreaker(CB_EVENT).getState())
                .isEqualTo(CircuitBreaker.State.CLOSED);
    }

    // =========================================================================
    // 3. CIRCUIT BREAKER — ouverture, fail-fast, reprise
    // =========================================================================

    @Test
    void circuitBreakerOpensOnOutageFailsFastAndRecoversToClosedAfterWait() throws Exception {
        eventStatus.set(500);

        // Dépasser le seuil d'échec (3 requêtes / seuil 50 %)
        for (int i = 0; i < 3; i++) {
            performBooking(UUID.randomUUID()).andExpect(status().isServiceUnavailable());
        }

        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker(CB_EVENT);
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        // Fail-fast : le stub ne doit pas être appelé quand le CB est OPEN
        int hitsWhenOpen = eventHits.get();
        performBooking(UUID.randomUUID()).andExpect(status().isServiceUnavailable());
        assertThat(eventHits.get()).isEqualTo(hitsWhenOpen);  // aucun appel réseau

        // Remettre le service en état et attendre que le CB passe en HALF_OPEN
        eventStatus.set(200);
        Thread.sleep(450);  // waitDurationInOpenState = 300 ms

        // La requête sonde passe et le CB se referme
        performBooking(UUID.randomUUID())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"));
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    // =========================================================================
    // 4. INDISPONIBILITÉ CUSTOMER → 503 immédiat
    // =========================================================================

    @Test
    void returns503WhenCustomerServiceIsDown() throws Exception {
        customerStatus.set(500);

        performBooking(UUID.randomUUID())
                .andExpect(status().isServiceUnavailable());
    }

    // =========================================================================
    // 5. REPRISE BORNÉE — le CB se referme après une seule sonde réussie
    // =========================================================================

    @Test
    void circuitBreakerClosesAfterSingleProbeCallSucceeds() throws Exception {
        // Ouvrir le CB
        eventStatus.set(500);
        for (int i = 0; i < 3; i++) performBooking(UUID.randomUUID());

        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker(CB_EVENT);
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        // Attendre la fenêtre HALF_OPEN
        eventStatus.set(200);
        Thread.sleep(450);
        assertThat(cb.getState()).isIn(CircuitBreaker.State.OPEN, CircuitBreaker.State.HALF_OPEN);

        // La sonde réussit → CLOSED
        performBooking(UUID.randomUUID()).andExpect(status().isCreated());
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private org.springframework.test.web.servlet.ResultActions performBooking(UUID eventId) throws Exception {
        return mvc.perform(post("/api/v1/bookings")
                .with(jwt()
                        .jwt(j -> j.claim("sub", "user-77"))
                        .authorities(
                                new SimpleGrantedAuthority("ROLE_CLIENT"),
                                new SimpleGrantedAuthority("SCOPE_customer:self")))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"eventId":"%s","quantity":1}
                        """.formatted(eventId)));
    }

    private static void respond(HttpExchange exchange, int code, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(code, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
