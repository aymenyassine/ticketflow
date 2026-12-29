package com.ticketflow.assistantservice;

import com.sun.net.httpserver.HttpServer;
import com.ticketflow.assistantservice.llm.GeminiLlmClient;
import com.ticketflow.assistantservice.llm.LlmClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class GeminiLlmClientTest {

    private static HttpServer geminiStub;
    private static final AtomicInteger statusCode = new AtomicInteger(200);
    private static final AtomicLong responseDelayMs = new AtomicLong(0);
    private static final AtomicReference<String> responseBody = new AtomicReference<>();
    private static final AtomicReference<String> lastApiKeyHeader = new AtomicReference<>();
    private static final AtomicReference<String> lastRequestUri = new AtomicReference<>();
    private static final AtomicReference<String> lastRequestBody = new AtomicReference<>();

    private final ObjectMapper objectMapper = new ObjectMapper();
    private GeminiLlmClient client;

    @BeforeAll
    static void startStub() throws Exception {
        geminiStub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        geminiStub.createContext("/", exchange -> {
            lastApiKeyHeader.set(exchange.getRequestHeaders().getFirst("x-goog-api-key"));
            lastRequestUri.set(exchange.getRequestURI().toString());
            lastRequestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));

            long delay = responseDelayMs.get();
            if (delay > 0) {
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }

            byte[] bytes = responseBody.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(statusCode.get(), bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        geminiStub.start();
    }

    @AfterAll
    static void stopStub() {
        if (geminiStub != null) {
            geminiStub.stop(0);
        }
    }

    @BeforeEach
    void setUp() {
        statusCode.set(200);
        responseDelayMs.set(0);
        lastApiKeyHeader.set(null);
        lastRequestUri.set(null);
        lastRequestBody.set(null);
        String baseUrl = "http://127.0.0.1:" + geminiStub.getAddress().getPort();
        client = new GeminiLlmClient(baseUrl, "test-gemini-key", "gemini-2.5-flash", 500, 500);
    }

    @Test
    void parsesToolAndArgumentsForTextQueryWithTypos() throws Exception {
        responseBody.set("""
                {
                  "candidates": [{
                    "content": {
                      "parts": [{
                        "text": "{\\"tool\\":\\"search_public_events\\",\\"arguments\\":{\\"city\\":\\"Tetouan\\"},\\"reply\\":\\"Je cherche les événements à Tétouan.\\"}"
                      }]
                    }
                  }]
                }
                """);

        LlmClient.LlmResponse res = client.complete(List.of(), "ya til des evnement a tetouan ?");

        assertThat(res.toolSuggested()).isTrue();
        assertThat(res.suggestedTool()).isEqualTo("search_public_events");
        assertThat(res.arguments()).containsEntry("city", "Tetouan");
        assertThat(res.text()).isEqualTo("Je cherche les événements à Tétouan.");
        assertThat(lastApiKeyHeader.get()).isEqualTo("test-gemini-key");
        assertThat(lastRequestUri.get()).isEqualTo("/models/gemini-2.5-flash:generateContent");
    }

    @Test
    void sendsBase64InlineDataForAudioAndParsesToolSuggestion() throws Exception {
        responseBody.set("""
                {
                  "candidates": [{
                    "content": {
                      "parts": [{
                        "text": "{\\"tool\\":\\"get_my_bookings\\",\\"arguments\\":{},\\"reply\\":\\"Je consulte vos réservations.\\"}"
                      }]
                    }
                  }]
                }
                """);

        byte[] audio = "fake-ogg-bytes".getBytes(StandardCharsets.UTF_8);
        LlmClient.LlmResponse res = client.completeAudio(audio, "audio/ogg");

        assertThat(res.toolSuggested()).isTrue();
        assertThat(res.suggestedTool()).isEqualTo("get_my_bookings");

        JsonNode sent = objectMapper.readTree(lastRequestBody.get());
        JsonNode inlineData = sent.path("contents").get(0).path("parts").get(0).path("inline_data");
        assertThat(inlineData.path("mime_type").asText()).isEqualTo("audio/ogg");
        assertThat(inlineData.path("data").asText())
                .isEqualTo(Base64.getEncoder().encodeToString(audio));
    }

    @Test
    void fallsBackToStubLlmClientOnHttp429TimeoutAndBlankApiKey() {
        // 1. HTTP 429 -> StubLlmClient
        statusCode.set(429);
        responseBody.set("{\"error\":{\"code\":429,\"message\":\"Quota exceeded\"}}");

        LlmClient.LlmResponse res429 = client.complete(List.of(), "Quels événements sont disponibles ?");
        assertThat(res429.toolSuggested()).isTrue();
        assertThat(res429.suggestedTool()).isEqualTo("search_public_events");

        LlmClient.LlmResponse audio429 = client.completeAudio(new byte[]{1, 2, 3}, "audio/ogg");
        assertThat(audio429.toolSuggested()).isFalse();
        assertThat(audio429.text()).contains("temporairement indisponible");

        // 2. Timeout -> StubLlmClient
        statusCode.set(200);
        responseDelayMs.set(900);
        responseBody.set("{}");

        LlmClient.LlmResponse resTimeout = client.complete(List.of(), "Mes réservations");
        assertThat(resTimeout.toolSuggested()).isTrue();
        assertThat(resTimeout.suggestedTool()).isEqualTo("get_my_bookings");

        // 3. Blank API key -> StubLlmClient directly without network call
        String baseUrl = "http://127.0.0.1:" + geminiStub.getAddress().getPort();
        GeminiLlmClient blankKeyClient = new GeminiLlmClient(baseUrl, "   ", "gemini-2.5-flash", 500, 500);
        lastRequestUri.set(null);

        LlmClient.LlmResponse resBlank = blankKeyClient.complete(List.of(), "Bonjour");
        assertThat(resBlank.toolSuggested()).isFalse();
        assertThat(resBlank.text()).contains("TicketFlow");
        assertThat(lastRequestUri.get()).isNull();
    }
}
