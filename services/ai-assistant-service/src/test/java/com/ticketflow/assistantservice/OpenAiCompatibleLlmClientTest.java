package com.ticketflow.assistantservice;

import com.sun.net.httpserver.HttpServer;
import com.ticketflow.assistantservice.llm.LlmClient;
import com.ticketflow.assistantservice.llm.OpenAiCompatibleLlmClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class OpenAiCompatibleLlmClientTest {

    private static HttpServer openAiStub;
    private static final AtomicReference<String> responseBody = new AtomicReference<>();
    private static final AtomicReference<String> lastAuthHeader = new AtomicReference<>();

    private OpenAiCompatibleLlmClient client;

    @BeforeAll
    static void startStub() throws Exception {
        openAiStub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        openAiStub.createContext("/chat/completions", exchange -> {
            lastAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] bytes = responseBody.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        openAiStub.start();
    }

    @AfterAll
    static void stopStub() {
        if (openAiStub != null) openAiStub.stop(0);
    }

    @BeforeEach
    void setUp() {
        lastAuthHeader.set(null);
        String baseUrl = "http://127.0.0.1:" + openAiStub.getAddress().getPort();
        client = new OpenAiCompatibleLlmClient(baseUrl, "test-api-key", "gpt-4o-mini", 1000, 1000);
    }

    @Test
    void parsesTextCompletionAndSendsBearerApiKey() {
        responseBody.set("""
                {"choices":[{"message":{"role":"assistant","content":"Bonjour ! Comment puis-je vous aider ?"}}]}
                """);

        LlmClient.LlmResponse res = client.complete(List.of(), "Bonjour");

        assertThat(res.toolSuggested()).isFalse();
        assertThat(res.text()).isEqualTo("Bonjour ! Comment puis-je vous aider ?");
        assertThat(lastAuthHeader.get()).isEqualTo("Bearer test-api-key");
    }

    @Test
    void parsesToolCallSuggestion() {
        responseBody.set("""
                {"choices":[{"message":{"role":"assistant","content":"","tool_calls":[{"id":"call_1","type":"function","function":{"name":"search_public_events","arguments":"{}"}}]}}]}
                """);

        LlmClient.LlmResponse res = client.complete(List.of(), "Quels concerts ce week-end ?");

        assertThat(res.toolSuggested()).isTrue();
        assertThat(res.suggestedTool()).isEqualTo("search_public_events");
    }
}
