package com.example.booking_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.booking_service.client.CustomerFeignClient;
import com.example.booking_service.client.EventCatalogueFeignClient;
import com.example.booking_service.client.EventInventoryFeignClient;
import com.example.booking_service.client.dto.CustomerEligibilityView;
import com.example.booking_service.client.dto.CustomerView;
import com.example.booking_service.client.dto.EventView;
import com.example.booking_service.client.dto.InventoryHoldRequest;
import com.example.booking_service.client.dto.InventoryHoldView;
import com.example.booking_service.entities.HoldReference;
import com.example.booking_service.entities.HoldState;
import com.example.booking_service.repos.BookingRepo;
import com.example.booking_service.repos.HoldReferenceRepo;
import com.example.booking_service.service.InventoryCompensationService;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

/** What a client really receives through the servlet container, including the /error fallback MockMvc skips. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:tf014-errors;DB_CLOSE_DELAY=-1",
        "ticketflow.booking.distributed-inventory=true",
        "ticketflow.booking.client-secret=unit-test-value"})
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class BookingApiErrorsTest {
    private static final AtomicInteger ISSUED = new AtomicInteger();
    private static HttpServer identity;

    @LocalServerPort int port;
    @Autowired BookingRepo bookings;
    @Autowired InventoryCompensationService compensation;
    @MockitoSpyBean HoldReferenceRepo references;
    @MockitoBean CustomerFeignClient customers;
    @MockitoBean EventCatalogueFeignClient catalogue;
    @MockitoBean EventInventoryFeignClient inventory;
    @MockitoBean JwtDecoder decoder;
    private final HttpClient http = HttpClient.newHttpClient();
    private final UUID eventId = UUID.randomUUID();
    private final UUID tierId = UUID.randomUUID();

    @DynamicPropertySource
    static void startIdentityProvider(DynamicPropertyRegistry registry) throws IOException {
        identity = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        identity.createContext("/", exchange -> {
            byte[] body = "{\"access_token\":\"svc-%d\",\"expires_in\":3600}".formatted(ISSUED.incrementAndGet()).getBytes();
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        identity.start();
        registry.add("ticketflow.booking.token-uri", () -> "http://127.0.0.1:" + identity.getAddress().getPort() + "/token");
    }

    @AfterAll static void stopIdentityProvider() { identity.stop(0); }

    @BeforeEach void setUp() {
        references.deleteAll();
        bookings.deleteAll();
        when(decoder.decode(anyString())).thenReturn(Jwt.withTokenValue("client").header("alg", "none").subject("s")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60))
                .claim("scope", "customer:self booking:internal").claim("realm_access", Map.of("roles", List.of("CLIENT"))).build());
        when(customers.me(anyString())).thenReturn(new CustomerView(1L));
        when(customers.eligibility(anyString())).thenReturn(new CustomerEligibilityView(1L, true, true));
        when(catalogue.getPublished(eventId)).thenReturn(new EventView(eventId, "Concert",
                Instant.now().plusSeconds(7200), BigDecimal.TEN, 100, "PUBLISHED",
                List.of(new EventView.TierView(tierId, "VIP", BigDecimal.TEN, 100, 10, null, null))));
        when(inventory.hold(any(), any(), any(), any())).thenAnswer(call -> {
            InventoryHoldRequest request = call.getArgument(3);
            return new InventoryHoldView(UUID.randomUUID(), eventId, request.tierId(), "Concert", request.quantity(),
                    BigDecimal.TEN, BigDecimal.TEN, "MAD", Instant.now().plusSeconds(900));
        });
    }

    // --- Server failures ---

    @Test void unavailableDatabaseIsA503WithoutDetails() throws Exception {
        for (RuntimeException failure : List.of(
                new DataAccessResourceFailureException("jdbc:mysql://db-interne:3306 refused"),
                new CannotCreateTransactionException("jdbc:mysql://db-interne:3306 refused"),
                new TransactionSystemException("jdbc:mysql://db-interne:3306 lost"))) {
            doThrow(failure).when(references).saveAllAndFlush(any());
            assertProblem(book(oneTicket()), 503);
        }
    }

    @Test void databaseConflictsStayA409EvenInsideATransactionFailure() throws Exception {
        for (RuntimeException failure : List.of(
                new DataIntegrityViolationException("Duplicate entry 'client-key'"),
                new CannotAcquireLockException("deadlock on db-interne"),
                new TransactionSystemException("commit", new DataIntegrityViolationException("Duplicate entry")))) {
            doThrow(failure).when(references).saveAllAndFlush(any());
            assertProblem(book(oneTicket()), 409);
        }
    }

    @Test void unexpectedErrorIsA500LoggedWithoutClientData(CapturedOutput output) throws Exception {
        doThrow(new UnsupportedOperationException("client-key db-interne")).when(references).saveAllAndFlush(any());
        assertProblem(book(oneTicket()), 500);
        assertThat(output).contains("Unexpected error", "UnsupportedOperationException")
                .doesNotContain("client-key db-interne");
    }

    @Test void securityAndSpringMvcStatusesAreUnchanged() throws Exception {
        assertThat(send("POST", "/api/v1/bookings", "{").statusCode()).isEqualTo(400);
        assertThat(send("DELETE", "/api/v1/bookings/me", null).statusCode()).isEqualTo(405);
        when(customers.eligibility(anyString())).thenReturn(null); // the controller throws ResponseStatusException
        assertProblem(book(oneTicket()), 503);
        doThrow(new AccessDeniedException("no")).when(customers).me(anyString());
        assertThat(send("GET", "/api/v1/bookings/me", null).statusCode()).isEqualTo(403);
    }

    // --- Refused service token ---

    @ParameterizedTest @ValueSource(ints = {401, 403})
    void serviceTokenRefusedOnHoldIsOurProblemNotTheClients(int refusal) throws Exception {
        doThrow(FakeEventInventory.status(refusal)).when(inventory).hold(any(), any(), any(), any());

        assertProblem(book(oneTicket()), 503);

        assertThat(references.findAll()).singleElement().satisfies(line -> {
            assertThat(line.getState()).isEqualTo(HoldState.REJECTED);
            assertThat(line.getLastError()).isEqualTo("HTTP_" + refusal);
        });
    }

    @ParameterizedTest @ValueSource(ints = {401, 403})
    void serviceTokenRefusedOnCommitIsOurProblemNotTheCallers(int refusal) throws Exception {
        UUID id = booked();
        doThrow(FakeEventInventory.status(refusal)).when(inventory).commit(any(), any(), any(), any(), any());

        assertProblem(send("POST", "/internal/v1/bookings/" + id + "/confirm?paymentId=" + UUID.randomUUID(), null), 503);

        assertThat(line(id).getState()).isEqualTo(HoldState.COMMITTING);
        assertThat(line(id).getLastError()).isEqualTo("HTTP_" + refusal);
    }

    @Test void customerRefusalKeepsItsStatus() throws Exception {
        doThrow(FakeEventInventory.status(403)).when(customers).me(anyString());
        assertThat(send("GET", "/api/v1/bookings/me", null).statusCode()).isEqualTo(403);
    }

    @Test void refusedTokenIsRenewedForTheNextHoldAndCommit() throws Exception {
        booked(); // caches a token
        String stale = "Bearer svc-" + ISSUED.get();
        doThrow(FakeEventInventory.status(401)).when(inventory).hold(any(), eq(stale), any(), any());
        assertThat(book(oneTicket()).statusCode()).isEqualTo(503);
        UUID id = booked();

        stale = "Bearer svc-" + ISSUED.get();
        doThrow(FakeEventInventory.status(401)).when(inventory).commit(any(), any(), eq(stale), any(), any());
        String confirm = "/internal/v1/bookings/" + id + "/confirm?paymentId=" + UUID.randomUUID();
        assertThat(send("POST", confirm, null).statusCode()).isEqualTo(503);
        assertThat(send("POST", confirm, null).statusCode()).isEqualTo(200);
    }

    @Test void refusedTokenIsRenewedForTheNextRelease() throws Exception {
        UUID id = booked();
        String stale = "Bearer svc-" + ISSUED.get();
        doThrow(FakeEventInventory.status(401)).when(inventory).release(any(), any(), eq(stale));
        assertThat(send("POST", "/api/v1/bookings/" + id + "/cancel", null).statusCode()).isEqualTo(200);
        assertThat(line(id).getLastError()).isEqualTo("HTTP_401");

        compensation.retry(line(id).getId(), Instant.now().plusSeconds(60));

        assertThat(line(id).getState()).isEqualTo(HoldState.RELEASED);
    }

    // --- Input ---

    @Test void nullOrTooManyLinesAreA400BeforeAnyCall() throws Exception {
        String line = "{\"tierId\":\"%s\",\"quantity\":1}".formatted(tierId);
        assertProblem(book("\"lines\":[null]"), 400);
        assertProblem(book("\"lines\":[{\"quantity\":1}]"), 400);
        assertProblem(book("\"lines\":[" + String.join(",", Collections.nCopies(11, line)) + "]"), 400);
        verifyNoInteractions(inventory);
        assertThat(book("\"lines\":[" + String.join(",", Collections.nCopies(10, line)) + "]").statusCode()).isEqualTo(201);
    }

    // --- Helpers ---

    private String oneTicket() { return "\"tierId\":\"" + tierId + "\",\"quantity\":1"; }

    private HttpResponse<String> book(String rest) throws Exception {
        return send("POST", "/api/v1/bookings", "{\"eventId\":\"" + eventId + "\"," + rest + "}");
    }

    private UUID booked() throws Exception {
        HttpResponse<String> response = book(oneTicket());
        assertThat(response.statusCode()).isEqualTo(201);
        return UUID.fromString(response.body().replaceAll("^\\{\"id\":\"([^\"]+)\".*", "$1"));
    }

    private HoldReference line(UUID bookingId) {
        return references.findByBookingIdOrderByLineNo(bookingId).getFirst();
    }

    private HttpResponse<String> send(String method, String path, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json").header("Authorization", "Bearer client")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static void assertProblem(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        assertThat(response.body()).contains("\"status\":" + status).doesNotContain("db-interne", "client-key", "svc-");
    }
}
