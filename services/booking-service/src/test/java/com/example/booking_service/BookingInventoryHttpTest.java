package com.example.booking_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking_service.client.CustomerFeignClient;
import com.example.booking_service.client.EventCatalogueFeignClient;
import com.example.booking_service.client.ServiceTokenProvider;
import com.example.booking_service.client.dto.CustomerEligibilityView;
import com.example.booking_service.client.dto.CustomerView;
import com.example.booking_service.client.dto.EventView;
import com.example.booking_service.entities.HoldReference;
import com.example.booking_service.entities.HoldState;
import com.example.booking_service.repos.BookingRepo;
import com.example.booking_service.repos.HoldReferenceRepo;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Real HTTP answers from Event, seen through OpenFeign and the circuit breaker. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:tf014-http;DB_CLOSE_DELAY=-1",
        "ticketflow.booking.distributed-inventory=true",
        "spring.cloud.discovery.enabled=true",
        "resilience4j.timelimiter.configs.default.timeoutDuration=1s"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BookingInventoryHttpTest {
    private static HttpServer server;
    private static volatile int holdStatus;
    private static volatile int releaseStatus;
    private static volatile long releaseDelayMs;

    @Autowired MockMvc mvc;
    @Autowired BookingRepo bookings;
    @Autowired HoldReferenceRepo references;
    @MockitoBean CustomerFeignClient customers;
    @MockitoBean EventCatalogueFeignClient catalogue;
    @MockitoBean ServiceTokenProvider tokens;
    private final UUID eventId = UUID.randomUUID();
    private final UUID tierId = UUID.randomUUID();

    @DynamicPropertySource
    static void startEvent(DynamicPropertyRegistry registry) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            boolean hold = exchange.getRequestMethod().equals("POST");
            if (!hold) {
                try { Thread.sleep(releaseDelayMs); } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
            }
            int status = hold ? holdStatus : releaseStatus;
            byte[] body = (hold && status == 201 ? """
                    {"holdId":"%s","eventId":"%s","tierId":"%s","title":"Concert","quantity":1,"unitPrice":10,"expiresAt":"%s"}
                    """.formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), Instant.now().plusSeconds(900))
                    : "").getBytes();
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
            if (body.length > 0) exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        registry.add("spring.cloud.discovery.client.simple.instances.event-service[0].uri",
                () -> "http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterAll static void stopEvent() { server.stop(0); }

    @BeforeEach void setUp() {
        references.deleteAll();
        bookings.deleteAll();
        holdStatus = 201;
        releaseStatus = 204;
        releaseDelayMs = 0;
        when(tokens.authorizationHeader()).thenReturn("Bearer service-token");
        when(customers.me(anyString())).thenReturn(new CustomerView(7L));
        when(customers.eligibility(anyString())).thenReturn(new CustomerEligibilityView(7L, true, true));
        when(catalogue.getPublished(eventId)).thenReturn(new EventView(eventId, "Concert",
                Instant.now().plusSeconds(7200), BigDecimal.TEN, 100, "PUBLISHED",
                List.of(new EventView.TierView(tierId, "Standard", BigDecimal.TEN, 100, 10, null, null))));
    }

    @Test void acknowledgedReleaseIsReleased() throws Exception {
        assertThat(cancelAndRead().getState()).isEqualTo(HoldState.RELEASED);
    }

    @Test void unknownHoldHasNothingLeftToRelease() throws Exception {
        releaseStatus = 404;
        assertThat(cancelAndRead().getState()).isEqualTo(HoldState.RELEASED);
    }

    @Test void conflictStaysPending() throws Exception {
        releaseStatus = 409;
        HoldReference line = cancelAndRead();
        assertThat(line.getState()).isEqualTo(HoldState.RELEASE_PENDING);
        assertThat(line.getLastError()).isEqualTo("HTTP_409");
    }

    @Test void timeoutStaysPending() throws Exception {
        releaseDelayMs = 1500;
        HoldReference line = cancelAndRead();
        assertThat(line.getState()).isEqualTo(HoldState.RELEASE_PENDING);
        assertThat(line.getLastError()).isEqualTo("TIMEOUT");
    }

    @Test void refusedHoldIsAConflictWithoutBooking() throws Exception {
        holdStatus = 409;
        createBooking().andExpect(status().isConflict());
        assertThat(bookings.count()).isZero();
        assertThat(references.findAll()).singleElement()
                .satisfies(line -> assertThat(line.getState()).isEqualTo(HoldState.REJECTED));
    }

    private HoldReference cancelAndRead() throws Exception {
        createBooking().andExpect(status().isCreated());
        UUID id = bookings.findAll().getFirst().getId();
        mvc.perform(post("/api/v1/bookings/{id}/cancel", id).with(client())).andExpect(status().isOk());
        return references.findAll().getFirst();
    }

    private org.springframework.test.web.servlet.ResultActions createBooking() throws Exception {
        return mvc.perform(post("/api/v1/bookings").with(client()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"eventId\":\"%s\",\"tierId\":\"%s\",\"quantity\":1}".formatted(eventId, tierId)));
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor client() {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_CLIENT"));
    }
}
