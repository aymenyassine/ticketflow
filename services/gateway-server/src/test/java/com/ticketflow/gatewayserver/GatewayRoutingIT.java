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
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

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
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * TF-016 — Test de parcours Gateway de bout en bout :
 * JWT/rôles, routage vers le service aval, blocage des routes internes et propagation de corrélation.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(GatewayRoutingIT.TestRoutes.class)
class GatewayRoutingIT {

    private static HttpServer jwksServer;
    private static HttpServer bookingStub;
    private static RSAKey signingKey;
    private static String issuer;
    private static final AtomicReference<String> lastCorrelationSeen = new AtomicReference<>();

    @LocalServerPort
    int port;

    private final HttpClient client = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void registerServers(DynamicPropertyRegistry properties) throws Exception {
        signingKey = new RSAKeyGenerator(2048).keyID("gw-it").generate();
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
        properties.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", () -> issuer);

        bookingStub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        bookingStub.createContext("/api/v1/bookings", exchange -> {
            String corr = exchange.getRequestHeaders().getFirst("X-Correlation-ID");
            lastCorrelationSeen.set(corr);
            if (corr != null) {
                exchange.getResponseHeaders().set("X-Correlation-ID", corr);
            }
            byte[] payload = "{\"status\":\"OK\",\"via\":\"gateway-it\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
        bookingStub.start();
    }

    @AfterAll
    static void stopServers() {
        if (jwksServer != null) jwksServer.stop(0);
        if (bookingStub != null) bookingStub.stop(0);
    }

    @TestConfiguration
    static class TestRoutes {
        @Bean
        RouteLocator bookingTestRoute(RouteLocatorBuilder builder) {
            return builder.routes()
                    .route("booking-service-it", r -> r
                            .path("/booking-service/api/v1/**")
                            .filters(f -> f.stripPrefix(1))
                            .uri("http://127.0.0.1:" + bookingStub.getAddress().getPort()))
                    .build();
        }
    }

    @Test
    void enforcesJwtRolesRoutesBookingAndPropagatesCorrelationId() throws Exception {
        String clientJwt = token("CLIENT", "ticketflow-api", Instant.now().plusSeconds(300));
        String supportJwt = token("SUPPORT", "ticketflow-api", Instant.now().plusSeconds(300));
        String correlationId = "tf016-corr-12345";

        // 1. Sans JWT → 401
        HttpResponse<String> unauth = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/booking-service/api/v1/bookings"))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(401, unauth.statusCode());

        // 2. Mauvais rôle → 403
        HttpResponse<String> forbidden = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/booking-service/api/v1/bookings"))
                        .header("Authorization", "Bearer " + supportJwt)
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(403, forbidden.statusCode());

        // 3. Route interne bloquée même avec CLIENT → 403
        HttpResponse<String> internalBlocked = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/booking-service/internal/v1/bookings/abc"))
                        .header("Authorization", "Bearer " + clientJwt)
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(403, internalBlocked.statusCode());

        // 4. CLIENT valide + X-Correlation-ID → routé vers le stub aval avec corrélation préservée
        HttpResponse<String> ok = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/booking-service/api/v1/bookings"))
                        .header("Authorization", "Bearer " + clientJwt)
                        .header("X-Correlation-ID", correlationId)
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, ok.statusCode());
        assertEquals(correlationId, lastCorrelationSeen.get());
        assertNotNull(ok.headers().firstValue("X-Correlation-ID").orElse(null));
        assertEquals(correlationId, ok.headers().firstValue("X-Correlation-ID").orElseThrow());
    }

    private String token(String role, String audience, Instant expiry) throws Exception {
        var claims = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject("alice")
                .audience(audience)
                .expirationTime(Date.from(expiry))
                .claim("realm_access", Map.of("roles", List.of(role)))
                .build();
        var signed = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(),
                claims);
        signed.sign(new RSASSASigner(signingKey));
        return signed.serialize();
    }
}
