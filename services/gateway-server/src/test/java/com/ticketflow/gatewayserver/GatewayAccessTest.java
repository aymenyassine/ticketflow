package com.ticketflow.gatewayserver;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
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
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(GatewayAccessTest.Probe.class)
class GatewayAccessTest {
    private static final String PROFILE = "/customer-service/api/v1/customers/me";
    private static HttpServer keys;
    private static RSAKey signingKey;
    private static String issuer;
    @LocalServerPort int port;
    private final HttpClient client = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void issuer(DynamicPropertyRegistry properties) throws Exception {
        signingKey = new RSAKeyGenerator(2048).keyID("gateway-test").generate();
        keys = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        byte[] jwks = new JWKSet(signingKey.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        keys.createContext("/protocol/openid-connect/certs", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, jwks.length);
            try (var body = exchange.getResponseBody()) { body.write(jwks); }
        });
        keys.start();
        issuer = "http://127.0.0.1:" + keys.getAddress().getPort();
        properties.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", () -> issuer);
    }

    @AfterAll static void stopKeys() { keys.stop(0); }

    private String token(String role, String audience, Instant expiry) throws Exception {
        var claims = new JWTClaimsSet.Builder().issuer(issuer).subject("alice").audience(audience)
                .expirationTime(Date.from(expiry)).claim("realm_access", Map.of("roles", List.of(role))).build();
        var signed = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(), claims);
        signed.sign(new RSASSASigner(signingKey));
        return signed.serialize();
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
    }

    private int status(HttpRequest.Builder request) throws Exception {
        return client.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    @Test void checksSignedTokensAndKeepsInternalRoutesPrivate() throws Exception {
        var future = Instant.now().plusSeconds(300);
        String bearer = "Bearer " + token("CLIENT", "ticketflow-api", future);
        assertEquals(401, status(request(PROFILE)));
        assertEquals(200, status(request(PROFILE).header("Authorization", bearer)));
        assertEquals(403, status(request("/customer-service/internal/v1/customers/me").header("Authorization", bearer)));
        assertEquals(403, status(request("/ticket-service/internal/v1/bookings/123/ticket-usage").header("Authorization", bearer)));
        assertEquals(403, status(request("/ticket-service/api/v1/tickets/verify")
                .POST(HttpRequest.BodyPublishers.noBody()).header("Authorization", bearer)));
        assertEquals(200, status(request("/mcp-server/api/v1/mcp/tools")));
        assertEquals(401, status(request("/mcp-server/api/v1/mcp/tools/get_my_bookings")
                .POST(HttpRequest.BodyPublishers.noBody())));
        assertEquals(200, status(request("/mcp-server/api/v1/mcp/tools/get_my_bookings")
                .POST(HttpRequest.BodyPublishers.noBody()).header("Authorization", bearer)));
        assertEquals(403, status(request("/mcp-server/api/v1/mcp/tools/get_my_bookings")
                .POST(HttpRequest.BodyPublishers.noBody())
                .header("Authorization", "Bearer " + token("SUPPORT", "ticketflow-api", future))));
        assertEquals(403, status(request("/mcp-server/internal/v1/health").header("Authorization", bearer)));
        assertEquals(403, status(request(PROFILE).header("Authorization", "Bearer " + token("SUPPORT", "ticketflow-api", future))));
        assertEquals(401, status(request(PROFILE).header("Authorization", "Bearer " + token("CLIENT", "other-api", future))));
        assertEquals(401, status(request(PROFILE).header("Authorization", "Bearer " + token("CLIENT", "ticketflow-api", future.minusSeconds(600)))));
        assertEquals(200, status(request("/ai-assistant-service/api/v1/assistant/telegram/webhook")
                .POST(HttpRequest.BodyPublishers.noBody())));
        assertEquals(401, status(request("/ai-assistant-service/api/v1/assistant/chat")
                .POST(HttpRequest.BodyPublishers.noBody())));
        assertEquals(200, status(request("/ai-assistant-service/api/v1/assistant/chat")
                .POST(HttpRequest.BodyPublishers.noBody()).header("Authorization", bearer)));
        assertEquals(403, status(request("/ai-assistant-service/api/v1/assistant/chat")
                .POST(HttpRequest.BodyPublishers.noBody())
                .header("Authorization", "Bearer " + token("SUPPORT", "ticketflow-api", future))));
    }

    @Test void corsAllowsOnlyConfiguredOrigin() throws Exception {
        for (String origin : List.of("http://localhost:4200", "https://other.example")) {
            var response = client.send(request(PROFILE).method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                    .header("Origin", origin).header("Access-Control-Request-Method", "GET").build(),
                    HttpResponse.BodyHandlers.discarding());
            if (origin.equals("http://localhost:4200")) {
                assertEquals(200, response.statusCode());
                assertEquals(origin, response.headers().firstValue("Access-Control-Allow-Origin").orElseThrow());
            } else {
                assertEquals(403, response.statusCode());
            }
        }
    }

    @RestController
    static class Probe {
        @GetMapping(PROFILE) String profile() { return "ok"; }
        @GetMapping("/mcp-server/api/v1/mcp/tools") String mcpTools() { return "[]"; }
        @org.springframework.web.bind.annotation.PostMapping("/mcp-server/api/v1/mcp/tools/get_my_bookings")
        String mcpBookings() { return "{}"; }
        @org.springframework.web.bind.annotation.PostMapping("/ai-assistant-service/api/v1/assistant/telegram/webhook")
        String telegramWebhook() { return "{}"; }
        @org.springframework.web.bind.annotation.PostMapping("/ai-assistant-service/api/v1/assistant/chat")
        String assistantChat() { return "{}"; }
    }
}
