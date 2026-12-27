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
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayObservabilityTest {

    private static HttpServer keys;
    private static RSAKey signingKey;
    private static String issuer;

    @LocalServerPort
    int port;

    private final HttpClient client = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void issuer(DynamicPropertyRegistry properties) throws Exception {
        signingKey = new RSAKeyGenerator(2048).keyID("gateway-obs-test").generate();
        keys = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        byte[] jwks = new JWKSet(signingKey.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        keys.createContext("/protocol/openid-connect/certs", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, jwks.length);
            try (var body = exchange.getResponseBody()) {
                body.write(jwks);
            }
        });
        keys.start();
        issuer = "http://127.0.0.1:" + keys.getAddress().getPort();
        properties.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", () -> issuer);
    }

    @AfterAll
    static void stopKeys() {
        keys.stop(0);
    }

    private String token(String subject, String role) throws Exception {
        var claims = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject(subject)
                .audience("ticketflow-api")
                .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                .claim("realm_access", Map.of("roles", List.of(role)))
                .build();
        var signed = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(), claims);
        signed.sign(new RSASSASigner(signingKey));
        return signed.serialize();
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
    }

    @Test
    void publicHealthIsMinimalAndEchoesSanitizedCorrelationId() throws Exception {
        String cid = UUID.randomUUID().toString();
        var res = client.send(
                request("/actuator/health").header("X-Correlation-ID", cid).build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.headers().firstValue("X-Correlation-ID")).contains(cid);
        assertThat(res.body()).contains("\"status\":\"UP\"").doesNotContain("components", "details", "secret", "password");

        var invalidCidRes = client.send(
                request("/actuator/health").header("X-Correlation-ID", "invalid value with spaces").build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(invalidCidRes.statusCode()).isEqualTo(200);
        String generated = invalidCidRes.headers().firstValue("X-Correlation-ID").orElseThrow();
        assertThat(UUID.fromString(generated)).isNotNull();
    }

    @Test
    void adminMetricsDashboardAndAuditRequireAdminRole() throws Exception {
        String clientBearer = "Bearer " + token("alice", "CLIENT");
        String adminBearer = "Bearer " + token("ops-admin", "ADMIN");

        assertThat(client.send(request("/actuator/metrics").build(), HttpResponse.BodyHandlers.discarding()).statusCode())
                .isEqualTo(401);
        assertThat(client.send(request("/actuator/metrics").header("Authorization", clientBearer).build(),
                HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);
        assertThat(client.send(request("/api/v1/admin/health-dashboard").header("Authorization", clientBearer).build(),
                HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);

        var metricsRes = client.send(
                request("/actuator/metrics").header("Authorization", adminBearer).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(metricsRes.statusCode()).isEqualTo(200);

        var dashRes = client.send(
                request("/api/v1/admin/health-dashboard").header("Authorization", adminBearer).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(dashRes.statusCode()).isEqualTo(200);
        assertThat(dashRes.body()).contains("\"gatewayStatus\"");

        var auditRes = client.send(
                request("/api/v1/admin/audit").header("Authorization", adminBearer).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(auditRes.statusCode()).isEqualTo(200);
        assertThat(auditRes.body())
                .contains("\"actor\":\"ops-admin\"")
                .contains("\"action\":\"VIEW_HEALTH_DASHBOARD\"")
                .contains("\"timestamp\"");
    }
}
