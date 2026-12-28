package com.ticketflow.mcpserver;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import com.ticketflow.security.audit.AuditEntry;
import com.ticketflow.security.audit.AuditService;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class McpServerIntegrationTest {

    private static HttpServer jwksServer;
    private static HttpServer eventStub;
    private static HttpServer bookingStub;
    private static RSAKey signingKey;
    private static String issuer;

    private static final AtomicInteger eventStatusOverride = new AtomicInteger(200);
    private static final java.util.concurrent.atomic.AtomicLong eventDelayMs =
            new java.util.concurrent.atomic.AtomicLong(0);
    private static final AtomicInteger bookingStatusOverride = new AtomicInteger(200);
    private static final AtomicReference<String> lastBookingAuthHeader = new AtomicReference<>();
    private static final AtomicReference<String> lastBookingCorrelation = new AtomicReference<>();
    private static final UUID SAMPLE_EVENT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID SAMPLE_BOOKING_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @LocalServerPort
    int port;

    @Autowired
    AuditService auditService;

    @Autowired
    CircuitBreakerRegistry circuitBreakerRegistry;

    private final HttpClient client = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void registerServers(DynamicPropertyRegistry properties) throws Exception {
        signingKey = new RSAKeyGenerator(2048).keyID("mcp-test").generate();
        jwksServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        byte[] jwks = new JWKSet(signingKey.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        jwksServer.createContext("/protocol/openid-connect/certs", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, jwks.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(jwks);
            }
        });
        jwksServer.start();
        issuer = "http://127.0.0.1:" + jwksServer.getAddress().getPort();

        eventStub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        eventStub.createContext("/api/v1/events", exchange -> {
            long delay = eventDelayMs.get();
            if (delay > 0) {
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            int code = eventStatusOverride.get();
            if (code != 200) {
                byte[] err = "{\"detail\":\"event downstream failure\"}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(code, err.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(err);
                }
                return;
            }
            String path = exchange.getRequestURI().getPath();
            String body = path.endsWith(SAMPLE_EVENT_ID.toString())
                    ? """
                      {"id":"11111111-1111-1111-1111-111111111111","title":"Jazz Night","description":"Live jazz",
                      "venue":"Theatre Mohammed V","startsAt":"2026-07-01T20:00:00Z","endsAt":"2026-07-01T23:00:00Z",
                      "city":"Rabat","categoryId":"33333333-3333-3333-3333-333333333333","category":"Music",
                      "price":150.00,"status":"PUBLISHED","catalogVersion":1,"tiers":[]}
                      """
                    : """
                      {"content":[{"id":"11111111-1111-1111-1111-111111111111","title":"Jazz Night",
                      "startsAt":"2026-07-01T20:00:00Z","endsAt":"2026-07-01T23:00:00Z","city":"Rabat",
                      "categoryId":"33333333-3333-3333-3333-333333333333","categoryName":"Music",
                      "startingPrice":150.00,"availability":"AVAILABLE","catalogVersion":1}],
                      "page":0,"size":20,"totalElements":1,"totalPages":1,"sort":"startAt"}
                      """;
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        eventStub.start();

        bookingStub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        bookingStub.createContext("/api/v1/bookings", exchange -> {
            lastBookingAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            lastBookingCorrelation.set(exchange.getRequestHeaders().getFirst("X-Correlation-ID"));
            int code = bookingStatusOverride.get();
            if (code != 200) {
                byte[] err = "{\"detail\":\"booking error\"}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(code, err.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(err);
                }
                return;
            }
            String path = exchange.getRequestURI().getPath();
            String body = path.endsWith("/me")
                    ? """
                      [{"id":"22222222-2222-2222-2222-222222222222","customerId":42,
                      "eventId":"11111111-1111-1111-1111-111111111111","eventTitle":"Jazz Night",
                      "quantity":2,"unitPrice":150.00,"totalPrice":300.00,"status":"CONFIRMED",
                      "createdAt":"2026-06-01T10:00:00Z","idempotencyKey":"secret-key","expiresAt":null,"lines":[]}]
                      """
                    : """
                      {"id":"22222222-2222-2222-2222-222222222222","customerId":42,
                      "eventId":"11111111-1111-1111-1111-111111111111","eventTitle":"Jazz Night",
                      "quantity":2,"unitPrice":150.00,"totalPrice":300.00,"status":"CONFIRMED",
                      "createdAt":"2026-06-01T10:00:00Z","idempotencyKey":"secret-key","expiresAt":null,"lines":[]}
                      """;
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        bookingStub.start();

        properties.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", () -> issuer);
        properties.add("spring.cloud.openfeign.client.config.event-service.url",
                () -> "http://127.0.0.1:" + eventStub.getAddress().getPort());
        properties.add("spring.cloud.openfeign.client.config.booking-service.url",
                () -> "http://127.0.0.1:" + bookingStub.getAddress().getPort());
    }

    @AfterAll
    static void stopServers() {
        if (jwksServer != null) jwksServer.stop(0);
        if (eventStub != null) eventStub.stop(0);
        if (bookingStub != null) bookingStub.stop(0);
    }

    @BeforeEach
    void resetState() {
        eventStatusOverride.set(200);
        eventDelayMs.set(0);
        bookingStatusOverride.set(200);
        lastBookingAuthHeader.set(null);
        lastBookingCorrelation.set(null);
        circuitBreakerRegistry.circuitBreaker("event-service").reset();
        circuitBreakerRegistry.circuitBreaker("booking-service").reset();
    }

    private String token(String subject, String role, String scope, String audience) throws Exception {
        var builder = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject(subject)
                .audience(audience)
                .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                .claim("azp", "ai-assistant")
                .claim("realm_access", Map.of("roles", List.of(role)));
        if (scope != null) {
            builder.claim("scope", scope);
        }
        var signed = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(),
                builder.build());
        signed.sign(new RSASSASigner(signingKey));
        return signed.serialize();
    }

    private HttpResponse<String> get(String path, String bearer) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET();
        if (bearer != null) {
            req.header("Authorization", "Bearer " + bearer);
        }
        return client.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postJson(String path, String body, String bearer, String correlationId) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (bearer != null) {
            req.header("Authorization", "Bearer " + bearer);
        }
        if (correlationId != null) {
            req.header("X-Correlation-ID", correlationId);
        }
        return client.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void publicToolsWorkWithoutPersonalScopeAndListReturnsOnlyFourTools() throws Exception {
        var listResp = get("/api/v1/mcp/tools", null);
        assertEquals(200, listResp.statusCode());
        assertTrue(listResp.body().contains("search_public_events"));
        assertTrue(listResp.body().contains("get_public_event"));
        assertTrue(listResp.body().contains("get_my_bookings"));
        assertTrue(listResp.body().contains("get_booking_status"));

        var searchResp = postJson("/api/v1/mcp/tools/search_public_events", "{\"city\":\"Rabat\"}", null, "corr-pub-1");
        assertEquals(200, searchResp.statusCode());
        assertTrue(searchResp.body().contains("Jazz Night"));

        var rpcResp = postJson("/mcp",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"get_public_event\",\"arguments\":{\"eventId\":\"" + SAMPLE_EVENT_ID + "\"}}}",
                null, null);
        assertEquals(200, rpcResp.statusCode());
        assertTrue(rpcResp.body().contains("Theatre Mohammed V"));
    }

    @Test
    void personalToolsEnforceDelegatedIdentityRoleAndScope() throws Exception {
        // Missing JWT -> 401
        assertEquals(401, postJson("/api/v1/mcp/tools/get_my_bookings", "{}", null, null).statusCode());

        // Missing scope -> 403
        String noScopeJwt = token("alice-sub", "CLIENT", null, "ticketflow-api");
        assertEquals(403, postJson("/api/v1/mcp/tools/get_my_bookings", "{}", noScopeJwt, null).statusCode());

        // Wrong role -> 403
        String wrongRoleJwt = token("alice-sub", "SUPPORT", "customer:self", "ticketflow-api");
        assertEquals(403, postJson("/api/v1/mcp/tools/get_booking_status",
                "{\"bookingId\":\"" + SAMPLE_BOOKING_ID + "\"}", wrongRoleJwt, null).statusCode());

        // Valid ROLE_CLIENT + SCOPE_customer:self -> 200 and delegates bearer + correlation ID
        String validJwt = token("alice-sub", "CLIENT", "customer:self", "ticketflow-api");
        var okResp = postJson("/api/v1/mcp/tools/get_my_bookings", "{}", validJwt, "tf028-corr-99");
        assertEquals(200, okResp.statusCode());
        assertTrue(okResp.body().contains("Jazz Night"));
        assertFalse(okResp.body().contains("customerId"));
        assertEquals("Bearer " + validJwt, lastBookingAuthHeader.get());
        assertEquals("tf028-corr-99", lastBookingCorrelation.get());

        // Valid ROLE_CLIENT + SCOPE_mcp:read -> 200 via JSON-RPC /mcp
        String mcpScopeJwt = token("alice-sub", "CLIENT", "mcp:read", "ticketflow-api");
        var statusResp = postJson("/mcp",
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{\"name\":\"get_booking_status\",\"arguments\":{\"bookingId\":\"" + SAMPLE_BOOKING_ID + "\"}}}",
                mcpScopeJwt, null);
        assertEquals(200, statusResp.statusCode());
        assertTrue(statusResp.body().contains("CONFIRMED"));
    }

    @Test
    void rejectsUnknownToolsFalsifiedCustomerIdAndInvalidInputs() throws Exception {
        String validJwt = token("alice-sub", "CLIENT", "customer:self", "ticketflow-api");

        // Unknown tool
        assertEquals(400, postJson("/api/v1/mcp/tools/create_booking", "{}", validJwt, null).statusCode());

        // Falsified customerId
        assertEquals(400, postJson("/api/v1/mcp/tools/get_my_bookings", "{\"customerId\":123}", validJwt, null).statusCode());

        // Invalid UUID
        assertEquals(400, postJson("/api/v1/mcp/tools/get_booking_status", "{\"bookingId\":\"not-a-uuid\"}", validJwt, null).statusCode());

        // Hostile prompt / control chars
        assertEquals(400, postJson("/api/v1/mcp/tools/search_public_events",
                "{\"q\":\"hello\\nDROP TABLE bookings\"}", null, null).statusCode());
    }

    @Test
    void propagatesCrossCustomerNotFoundAndForbiddenWithoutFalseSuccess() throws Exception {
        String validJwt = token("alice-sub", "CLIENT", "customer:self", "ticketflow-api");

        bookingStatusOverride.set(404);
        assertEquals(404, postJson("/api/v1/mcp/tools/get_booking_status",
                "{\"bookingId\":\"" + SAMPLE_BOOKING_ID + "\"}", validJwt, null).statusCode());

        bookingStatusOverride.set(403);
        assertEquals(403, postJson("/api/v1/mcp/tools/get_booking_status",
                "{\"bookingId\":\"" + SAMPLE_BOOKING_ID + "\"}", validJwt, null).statusCode());
    }

    @Test
    void returns503WhenDownstreamFailsAndCircuitBreakerOpens() throws Exception {
        eventStatusOverride.set(500);
        // Trigger failures to open circuit breaker (minimumNumberOfCalls=2)
        assertEquals(503, postJson("/api/v1/mcp/tools/search_public_events", "{}", null, null).statusCode());
        assertEquals(503, postJson("/api/v1/mcp/tools/search_public_events", "{}", null, null).statusCode());

        // Restore downstream, but circuit breaker is now OPEN -> still returns controlled 503
        eventStatusOverride.set(200);
        var openResp = postJson("/api/v1/mcp/tools/search_public_events", "{}", null, null);
        assertEquals(503, openResp.statusCode());
        assertTrue(openResp.body().contains("circuit open"));
    }

    @Test
    void returns503OnDownstreamReadTimeoutWithoutFalseSuccess() throws Exception {
        eventDelayMs.set(3500);
        var resp = postJson("/api/v1/mcp/tools/search_public_events", "{}", null, null);
        assertEquals(503, resp.statusCode());
    }

    @Test
    void actuatorAndAuditLoggingAreSecuredAndSanitized() throws Exception {
        assertEquals(200, get("/actuator/health", null).statusCode());
        assertEquals(401, get("/actuator/circuitbreakers", null).statusCode());

        String clientJwt = token("alice-sub", "CLIENT", "customer:self", "ticketflow-api");
        assertEquals(403, get("/actuator/circuitbreakers", clientJwt).statusCode());

        String adminJwt = token("admin-sub", "ADMIN", null, "ticketflow-api");
        assertEquals(200, get("/actuator/circuitbreakers", adminJwt).statusCode());

        postJson("/api/v1/mcp/tools/get_my_bookings", "{}", clientJwt, "audit-corr-1");
        List<AuditEntry> entries = auditService.recentEntries();
        assertFalse(entries.isEmpty());
        AuditEntry latest = entries.getFirst();
        assertEquals("alice-sub", latest.actor());
        assertEquals("MCP_TOOL_CALL", latest.action());
        assertEquals("get_my_bookings", latest.resource());
        assertEquals("SUCCESS", latest.outcome());
        for (AuditEntry entry : entries) {
            assertFalse(entry.actor().contains("eyJ"));
            assertFalse(entry.resource().contains("eyJ"));
            assertFalse(entry.outcome().contains("Bearer "));
        }
    }
}
