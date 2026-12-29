package com.example.booking_service;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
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

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TF-032 — Release smoke test for inter-service OpenFeign contracts (Booking -> Customer & Event)
 * and readiness endpoint without re-implementing the full saga.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("it")
class BookingFeignSmokeIT {

    private static final String CB_EVENT = "EventCatalogueFeignClientgetPublishedUUID";
    private static final String CB_ELIGIBILITY = "CustomerFeignClienteligibilityString";

    @Container
    @ServiceConnection
    @SuppressWarnings("resource")
    static final MySQLContainer<?> mysql =
            new MySQLContainer<>("mysql:8.4")
                    .withDatabaseName("booking_tf032_smoke")
                    .withUsername("ticketflow")
                    .withPassword("ticketflow");

    private static HttpServer customerServer;
    private static HttpServer eventServer;

    private static final AtomicInteger customerStatus = new AtomicInteger(200);
    private static final AtomicInteger eventStatus = new AtomicInteger(200);

    @Autowired
    MockMvc mvc;

    @Autowired
    CircuitBreakerRegistry circuitBreakerRegistry;

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) throws IOException {
        customerServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        customerServer.createContext("/", exchange -> {
            int code = customerStatus.get();
            String body = code == 200
                    ? """
                      {"customerId":88,"active":true,"bookingAllowed":true}
                      """
                    : """
                      {"detail":"customer upstream error"}
                      """;
            respond(exchange, code, body);
        });
        customerServer.start();

        eventServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        eventServer.createContext("/", exchange -> {
            int code = eventStatus.get();
            String path = exchange.getRequestURI().getPath();
            String id = path.substring(path.lastIndexOf('/') + 1);
            String body = code == 200
                    ? """
                      {"id":"%s","title":"Smoke Concert","startsAt":"%s","price":150.00,"capacity":400,"status":"PUBLISHED","tiers":[]}
                      """.formatted(id, Instant.now().plusSeconds(7200))
                    : """
                      {"detail":"event upstream error"}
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
        registry.add("ticketflow.booking.distributed-inventory", () -> "false");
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
        circuitBreakerRegistry.circuitBreaker(CB_EVENT).reset();
        circuitBreakerRegistry.circuitBreaker(CB_ELIGIBILITY).reset();
    }

    @Test
    void actuatorHealthIsUp() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void feignContractsSucceedWhenCustomerAndEventAreHealthy() throws Exception {
        UUID eventId = UUID.randomUUID();

        mvc.perform(post("/api/v1/bookings")
                        .with(jwt().jwt(j -> j.subject("smoke-user-1"))
                                .authorities(new SimpleGrantedAuthority("ROLE_CLIENT")))
                        .header("Idempotency-Key", "tf032-smoke-ok-" + eventId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"eventId":"%s","quantity":2}
                                """.formatted(eventId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.totalPrice").value(300.00));
    }

    @Test
    void feignReturnsControlled404WhenEventDoesNotExist() throws Exception {
        eventStatus.set(404);
        UUID eventId = UUID.randomUUID();

        mvc.perform(post("/api/v1/bookings")
                        .with(jwt().jwt(j -> j.subject("smoke-user-2"))
                                .authorities(new SimpleGrantedAuthority("ROLE_CLIENT")))
                        .header("Idempotency-Key", "tf032-smoke-404-" + eventId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"eventId":"%s","quantity":1}
                                """.formatted(eventId)))
                .andExpect(status().isNotFound());
    }

    @Test
    void feignReturnsControlled503WhenDownstreamIsUnavailable() throws Exception {
        customerStatus.set(503);
        UUID eventId = UUID.randomUUID();

        mvc.perform(post("/api/v1/bookings")
                        .with(jwt().jwt(j -> j.subject("smoke-user-3"))
                                .authorities(new SimpleGrantedAuthority("ROLE_CLIENT")))
                        .header("Idempotency-Key", "tf032-smoke-503-" + eventId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"eventId":"%s","quantity":1}
                                """.formatted(eventId)))
                .andExpect(status().isServiceUnavailable());
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
