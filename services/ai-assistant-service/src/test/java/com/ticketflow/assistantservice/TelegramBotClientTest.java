package com.ticketflow.assistantservice;

import com.sun.net.httpserver.HttpServer;
import com.ticketflow.assistantservice.telegram.TelegramBotClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class TelegramBotClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void doesNotCallTelegramApiWhenSendRepliesIsFalse() throws IOException {
        AtomicInteger requests = new AtomicInteger(0);
        startServer(200, "{\"ok\":true}", requests, new AtomicReference<>(), new AtomicReference<>(), new AtomicReference<>());

        TelegramBotClient client = new TelegramBotClient("bot-token-123", false, baseUrl(), 1000, 1000);
        client.sendMessage("chat-42", "Bonjour");

        assertThat(requests.get()).isZero();
    }

    @Test
    void sendsPostMessageToTelegramApiWhenEnabledWithToken() throws IOException {
        AtomicInteger requests = new AtomicInteger(0);
        AtomicReference<String> method = new AtomicReference<>();
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        startServer(200, "{\"ok\":true}", requests, method, path, body);

        TelegramBotClient client = new TelegramBotClient("bot-token-123", true, baseUrl(), 1000, 1000);
        client.sendMessage("chat-42", "Bonjour TicketFlow");

        assertThat(requests.get()).isEqualTo(1);
        assertThat(method.get()).isEqualTo("POST");
        assertThat(path.get()).isEqualTo("/botbot-token-123/sendMessage");

        JsonNode json = objectMapper.readTree(body.get());
        assertThat(json.get("chat_id").asText()).isEqualTo("chat-42");
        assertThat(json.get("text").asText()).isEqualTo("Bonjour TicketFlow");
    }

    @Test
    void catchesTelegramApiHttp500GracefullyWithoutThrowing() throws IOException {
        AtomicInteger requests = new AtomicInteger(0);
        startServer(500, "{\"ok\":false,\"description\":\"Internal Server Error\"}",
                requests, new AtomicReference<>(), new AtomicReference<>(), new AtomicReference<>());

        TelegramBotClient client = new TelegramBotClient("bot-token-123", true, baseUrl(), 1000, 1000);

        assertThatCode(() -> client.sendMessage("chat-42", "Bonjour"))
                .doesNotThrowAnyException();
        assertThat(requests.get()).isEqualTo(1);
    }

    private void startServer(
            int status,
            String responseBody,
            AtomicInteger requests,
            AtomicReference<String> method,
            AtomicReference<String> path,
            AtomicReference<String> body) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            method.set(exchange.getRequestMethod());
            path.set(exchange.getRequestURI().getPath());
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }
}
