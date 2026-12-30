package com.ticketflow.assistantservice;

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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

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
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.cloud.config.enabled=false",
                "eureka.client.enabled=false",
                "spring.datasource.url=jdbc:h2:mem:assistant-test;DB_CLOSE_DELAY=-1",
                "ticketflow.assistant.telegram.webhook-secret=test-telegram-secret",
                // Gemini demandé sans clé : le service démarre et répond avec le stub.
                "ticketflow.assistant.llm.provider=gemini",
                "spring.ai.google.genai.api-key="
        })
class AssistantControllerSecurityTest {

    private static HttpServer jwksServer;
    private static HttpServer mcpStub;
    private static RSAKey signingKey;
    private static String issuer;
    private static final AtomicReference<String> lastMcpAuthHeader = new AtomicReference<>();
    private static final AtomicLong updateSequence = new AtomicLong(1000);

    @LocalServerPort
    int port;

    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @DynamicPropertySource
    static void registerServers(DynamicPropertyRegistry properties) throws Exception {
        signingKey = new RSAKeyGenerator(2048).keyID("assistant-test").generate();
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

        mcpStub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mcpStub.createContext("/api/v1/mcp/tools/", exchange -> {
            lastMcpAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            String path = exchange.getRequestURI().getPath();
            String body = path.endsWith("get_my_bookings")
                    ? "{\"toolName\":\"get_my_bookings\",\"data\":[{\"id\":\"bk-1\",\"status\":\"CONFIRMED\"}]}"
                    : "{\"toolName\":\"search_public_events\",\"data\":[{\"title\":\"Jazz Night\"}]}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        mcpStub.start();

        properties.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", () -> issuer);
        properties.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
                () -> issuer + "/protocol/openid-connect/certs");
        properties.add("spring.security.oauth2.resourceserver.jwt.audiences", () -> "ticketflow-api");
        properties.add("ticketflow.assistant.mcp.base-url",
                () -> "http://127.0.0.1:" + mcpStub.getAddress().getPort());
    }

    @AfterAll
    static void stopServers() {
        if (jwksServer != null) jwksServer.stop(0);
        if (mcpStub != null) mcpStub.stop(0);
    }

    @BeforeEach
    void clearCapturedHeaders() {
        lastMcpAuthHeader.set(null);
    }

    @Test
    void enforcesRbacOnChatSessionsAndTelegramLink() throws Exception {
        String clientToken = "Bearer " + token("CLIENT", "client-user-1");
        String supportToken = "Bearer " + token("SUPPORT", "support-user-1");

        // /chat
        assertThat(postJson("/api/v1/assistant/chat", "{\"message\":\"Bonjour\"}", null).statusCode())
                .isEqualTo(401);
        assertThat(postJson("/api/v1/assistant/chat", "{\"message\":\"Bonjour\"}", supportToken).statusCode())
                .isEqualTo(403);
        HttpResponse<String> chatOk = postJson("/api/v1/assistant/chat", "{\"message\":\"Bonjour\"}", clientToken);
        assertThat(chatOk.statusCode()).isEqualTo(200);
        String sessionId = objectMapper.readTree(chatOk.body()).get("sessionId").asText();

        // /sessions/{id}
        assertThat(delete("/api/v1/assistant/sessions/" + sessionId, null).statusCode()).isEqualTo(401);
        assertThat(delete("/api/v1/assistant/sessions/" + sessionId, supportToken).statusCode()).isEqualTo(403);
        assertThat(delete("/api/v1/assistant/sessions/" + sessionId, clientToken).statusCode()).isEqualTo(204);

        // /telegram/link
        assertThat(postJson("/api/v1/assistant/telegram/link", "{}", null).statusCode()).isEqualTo(401);
        assertThat(postJson("/api/v1/assistant/telegram/link", "{}", supportToken).statusCode()).isEqualTo(403);
        HttpResponse<String> linkOk = postJson("/api/v1/assistant/telegram/link", "{}", clientToken);
        assertThat(linkOk.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(linkOk.body()).get("code").asText()).isNotBlank();
    }

    @Test
    void telegramWebhookValidatesSecretAndHandlesUnlinkedLinkAndLinkedFlows() throws Exception {
        long chatId = 987654321L;

        // 1. Missing or invalid secret -> 401
        assertThat(postWebhook(chatId, "Quels événements ?", null).statusCode()).isEqualTo(401);
        assertThat(postWebhook(chatId, "Quels événements ?", "wrong-secret").statusCode()).isEqualTo(401);

        // 2. Unlinked public query -> allowed (200, toolUsed=true, search_public_events)
        HttpResponse<String> publicRes = postWebhook(chatId, "Quels événements sont disponibles ?", "test-telegram-secret");
        assertThat(publicRes.statusCode()).isEqualTo(200);
        JsonNode publicJson = objectMapper.readTree(publicRes.body());
        assertThat(publicJson.get("linked").asBoolean()).isFalse();
        assertThat(publicJson.get("toolUsed").asBoolean()).isTrue();
        assertThat(publicJson.get("toolName").asText()).isEqualTo("search_public_events");
        assertThat(lastMcpAuthHeader.get()).isNull();

        // 3. Unlinked personal query -> denied with prompt to link
        HttpResponse<String> unlinkedPersonal = postWebhook(chatId, "Mes réservations ?", "test-telegram-secret");
        assertThat(unlinkedPersonal.statusCode()).isEqualTo(200);
        JsonNode unlinkedJson = objectMapper.readTree(unlinkedPersonal.body());
        assertThat(unlinkedJson.get("linked").asBoolean()).isFalse();
        assertThat(unlinkedJson.get("toolUsed").asBoolean()).isFalse();
        assertThat(unlinkedJson.get("reply").asText()).contains("/link");

        // 4. Generate link code via authenticated endpoint and link via /link <code>
        String clientToken = "Bearer " + token("CLIENT", "telegram-client-1");
        HttpResponse<String> linkCodeRes = postJson("/api/v1/assistant/telegram/link", "{}", clientToken);
        assertThat(linkCodeRes.statusCode()).isEqualTo(200);
        String code = objectMapper.readTree(linkCodeRes.body()).get("code").asText();

        HttpResponse<String> linkCmdRes = postWebhook(chatId, "/link " + code, "test-telegram-secret");
        assertThat(linkCmdRes.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(linkCmdRes.body()).get("linked").asBoolean()).isTrue();

        // 5. Linked personal query -> allowed with delegated bearer token
        HttpResponse<String> linkedPersonal = postWebhook(chatId, "Mes réservations ?", "test-telegram-secret");
        assertThat(linkedPersonal.statusCode()).isEqualTo(200);
        JsonNode linkedJson = objectMapper.readTree(linkedPersonal.body());
        assertThat(linkedJson.get("linked").asBoolean()).isTrue();
        assertThat(linkedJson.get("toolUsed").asBoolean()).isTrue();
        assertThat(linkedJson.get("toolName").asText()).isEqualTo("get_my_bookings");
        assertThat(lastMcpAuthHeader.get()).isEqualTo(clientToken);

        // 6. /reset clears session
        HttpResponse<String> resetRes = postWebhook(chatId, "/reset", "test-telegram-secret");
        assertThat(resetRes.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(resetRes.body()).get("reply").asText()).contains("réinitialisé");

        HttpResponse<String> revokeRes = delete("/api/v1/assistant/telegram/link", clientToken);
        assertThat(revokeRes.statusCode()).isEqualTo(204);
        HttpResponse<String> afterRevoke = postWebhook(chatId, "Mes réservations ?", "test-telegram-secret");
        assertThat(objectMapper.readTree(afterRevoke.body()).get("linked").asBoolean()).isFalse();
        assertThat(objectMapper.readTree(afterRevoke.body()).get("reply").asText()).contains("/link");
    }

    @Test
    void telegramWebhookRejectsVoiceExceedingDurationLimitCleanly() throws Exception {
        long chatId = 1122334455L;
        String payload = objectMapper.writeValueAsString(Map.of(
                "update_id", updateSequence.incrementAndGet(),
                "message", Map.of(
                        "chat", Map.of("id", chatId),
                        "voice", Map.of(
                                "file_id", "voice-file-too-long",
                                "duration", 61,
                                "mime_type", "audio/ogg",
                                "file_size", 102400))));

        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/assistant/telegram/webhook"))
                .header("Content-Type", "application/json")
                .header("X-Telegram-Bot-Api-Secret-Token", "test-telegram-secret")
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();

        HttpResponse<String> res = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(res.statusCode()).isEqualTo(200);
        JsonNode json = objectMapper.readTree(res.body());
        assertThat(json.get("toolUsed").asBoolean()).isFalse();
        assertThat(json.get("reply").asText()).contains("limite autorisée");
    }

    private HttpResponse<String> postWebhook(long chatId, String text, String secret) throws Exception {
        String payload = objectMapper.writeValueAsString(Map.of(
                "update_id", updateSequence.incrementAndGet(),
                "message", Map.of(
                        "chat", Map.of("id", chatId),
                        "text", text)));
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/assistant/telegram/webhook"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload));
        if (secret != null) {
            builder.header("X-Telegram-Bot-Api-Secret-Token", secret);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postJson(String path, String json, String authHeader) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json));
        if (authHeader != null) {
            builder.header("Authorization", authHeader);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> delete(String path, String authHeader) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .DELETE();
        if (authHeader != null) {
            builder.header("Authorization", authHeader);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String token(String role, String subject) throws Exception {
        var claims = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject(subject)
                .audience("ticketflow-api")
                .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                .claim("realm_access", Map.of("roles", List.of(role)))
                .build();
        var signed = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(), claims);
        signed.sign(new RSASSASigner(signingKey));
        return signed.serialize();
    }
}
