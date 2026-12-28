package com.example.booking_service;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies OpenFeign timeouts, Resilience4j circuit breakers, 4xx isolation, and recovery.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BookingResilienceTest {

    private static final String CB_EVENT = "EventCatalogueFeignClientgetPublishedUUID";
    private static final String CB_ELIGIBILITY = "CustomerFeignClienteligibilityString";

    private static HttpServer customerServer;
    private static HttpServer eventServer;
    private static final AtomicInteger customerStatus = new AtomicInteger(200);
    private static final AtomicInteger eventStatus = new AtomicInteger(200);
    private static final AtomicLong eventDelayMs = new AtomicLong(0);
    private static final AtomicInteger eventHits = new AtomicInteger(0);
    private static final AtomicInteger customerHits = new AtomicInteger(0);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private CircuitBreakerRegistry circuitBreakerRegistry;

    @DynamicPropertySource
    static void registerUpstreamServers(DynamicPropertyRegistry registry) throws IOException {
        customerServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        customerServer.createContext("/", exchange -> {
            customerHits.incrementAndGet();
            int code = customerStatus.get();
            String body = code == 200
                    ? """
                      {"customerId":42,"active":true,"bookingAllowed":true}
                      """
                    : """
                      {"detail":"upstream error"}
                      """;
            respond(exchange, code, body);
        });
        customerServer.start();

        eventServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        eventServer.createContext("/", exchange -> {
            eventHits.incrementAndGet();
            long delay = eventDelayMs.get();
            if (delay > 0) {
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            int code = eventStatus.get();
            String path = exchange.getRequestURI().getPath();
            String eventId = path.substring(path.lastIndexOf('/') + 1);
            String body = code == 200
                    ? """
                      {"id":"%s","title":"Resilience Concert","startsAt":"%s","price":50.00,"capacity":100,"status":"PUBLISHED","tiers":[]}
                      """.formatted(eventId, Instant.now().plusSeconds(3600))
                    : """
                      {"detail":"event error"}
                      """;
            respond(exchange, code, body);
        });
        eventServer.start();

        registry.add("spring.cloud.discovery.enabled", () -> true);
        registry.add("spring.cloud.discovery.client.simple.instances.customer-service[0].uri",
                () -> "http://127.0.0.1:" + customerServer.getAddress().getPort());
        registry.add("spring.cloud.discovery.client.simple.instances.event-service[0].uri",
                () -> "http://127.0.0.1:" + eventServer.getAddress().getPort());
        registry.add("spring.cloud.openfeign.client.config.default.connect-timeout", () -> 1000);
        registry.add("spring.cloud.openfeign.client.config.default.read-timeout", () -> 2000);
        registry.add("resilience4j.circuitbreaker.configs.default.slidingWindowSize", () -> 4);
        registry.add("resilience4j.circuitbreaker.configs.default.minimumNumberOfCalls", () -> 3);
        registry.add("resilience4j.circuitbreaker.configs.default.failureRateThreshold", () -> 50);
        registry.add("resilience4j.circuitbreaker.configs.default.waitDurationInOpenState", () -> "300ms");
        registry.add("resilience4j.circuitbreaker.configs.default.permittedNumberOfCallsInHalfOpenState", () -> 1);
        registry.add("resilience4j.timelimiter.configs.default.timeoutDuration", () -> "400ms");
    }

    @AfterAll
    static void stopServers() {
        if (customerServer != null) customerServer.stop(0);
        if (eventServer != null) eventServer.stop(0);
    }

    @BeforeEach
    void resetState() {
        customerStatus.set(200);
        eventStatus.set(200);
        eventDelayMs.set(0);
        eventHits.set(0);
        customerHits.set(0);
        circuitBreakerRegistry.circuitBreaker(CB_EVENT).reset();
        circuitBreakerRegistry.circuitBreaker(CB_ELIGIBILITY).reset();
    }

    @Test
    void returns503WhenDownstreamTimesOutWithoutLeakingInternalDetails() throws Exception {
        eventDelayMs.set(800);

        performBooking(UUID.randomUUID())
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("Customer or Event service is unavailable"));
    }

    @Test
    void ignores404ResponsesSoCircuitBreakerStaysClosed() throws Exception {
        eventStatus.set(404);

        for (int i = 0; i < 4; i++) {
            performBooking(UUID.randomUUID()).andExpect(status().isNotFound());
        }

        assertThat(circuitBreakerRegistry.circuitBreaker(CB_EVENT).getState())
                .isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void opensCircuitOnOutageFailsFastAndRecovers() throws Exception {
        eventStatus.set(500);

        for (int i = 0; i < 3; i++) {
            performBooking(UUID.randomUUID()).andExpect(status().isServiceUnavailable());
        }

        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker(CB_EVENT);
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        int hitsWhenOpened = eventHits.get();
        performBooking(UUID.randomUUID()).andExpect(status().isServiceUnavailable());
        assertThat(eventHits.get()).isEqualTo(hitsWhenOpened);

        eventStatus.set(200);
        Thread.sleep(450);

        performBooking(UUID.randomUUID())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"));
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    private org.springframework.test.web.servlet.ResultActions performBooking(UUID eventId) throws Exception {
        return mvc.perform(post("/api/v1/bookings")
                .with(jwt().jwt(jwt -> jwt.claim("sub", "user-42"))
                        .authorities(
                                new SimpleGrantedAuthority("ROLE_CLIENT"),
                                new SimpleGrantedAuthority("SCOPE_customer:self")))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"customerId":42,"eventId":"%s","quantity":1}
                        """.formatted(eventId)));
    }

    private static void respond(HttpExchange exchange, int statusCode, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(statusCode, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
