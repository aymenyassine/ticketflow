package com.ticketflow.assistantservice;

import com.sun.net.httpserver.HttpServer;
import com.ticketflow.assistantservice.mcp.McpClient;
import com.ticketflow.assistantservice.mcp.McpHttpGateway;
import com.ticketflow.assistantservice.mcp.McpTool;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class McpClientIntegrationTest {

    private static HttpServer mcpServer;
    private static final AtomicInteger statusCodeOverride = new AtomicInteger(200);
    private static final AtomicLong delayMs = new AtomicLong(0);
    private static final AtomicReference<String> lastPath = new AtomicReference<>();
    private static final AtomicReference<String> lastAuthHeader = new AtomicReference<>();
    private static final AtomicInteger requestCount = new AtomicInteger(0);

    private McpClient mcpClient;

    @BeforeAll
    static void startMockMcpServer() throws Exception {
        mcpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mcpServer.createContext("/api/v1/mcp/tools/", exchange -> {
            requestCount.incrementAndGet();
            lastPath.set(exchange.getRequestURI().getPath());
            lastAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));

            long sleep = delayMs.get();
            if (sleep > 0) {
                try {
                    Thread.sleep(sleep);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }

            int status = statusCodeOverride.get();
            byte[] body = (status == 200
                    ? "{\"toolName\":\"ok\",\"data\":{\"items\":[\"Event 1\"]}}"
                    : "{\"detail\":\"downstream error\"}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        mcpServer.start();
    }

    @AfterAll
    static void stopMockMcpServer() {
        if (mcpServer != null) mcpServer.stop(0);
    }

    @BeforeEach
    void setUp() {
        statusCodeOverride.set(200);
        delayMs.set(0);
        lastPath.set(null);
        lastAuthHeader.set(null);
        requestCount.set(0);

        String baseUrl = "http://127.0.0.1:" + mcpServer.getAddress().getPort();
        McpHttpGateway gateway = new McpHttpGateway(baseUrl, 1000, 500);
        mcpClient = new McpClient(
                gateway,
                "search_public_events,get_public_event,get_my_bookings,get_booking_status",
                "get_my_bookings,get_booking_status");
    }

    @Test
    void publicToolCallsMcpEndpointWithoutAuthorizationHeader() {
        McpTool.ToolResult result = mcpClient.invoke(
                new McpTool.ToolCall("search_public_events", Map.of("q", "jazz"), "Bearer user-jwt-token"),
                "anon-user",
                UUID.randomUUID());

        assertThat(result.success()).isTrue();
        assertThat(lastPath.get()).isEqualTo("/api/v1/mcp/tools/search_public_events");
        assertThat(lastAuthHeader.get()).isNull();
    }

    @Test
    void personalToolForwardsDelegatedIdentityHeader() {
        McpTool.ToolResult result = mcpClient.invoke(
                new McpTool.ToolCall("get_my_bookings", Map.of(), "Bearer user-jwt-token"),
                "client-1",
                UUID.randomUUID());

        assertThat(result.success()).isTrue();
        assertThat(lastPath.get()).isEqualTo("/api/v1/mcp/tools/get_my_bookings");
        assertThat(lastAuthHeader.get()).isEqualTo("Bearer user-jwt-token");
    }

    @Test
    void personalToolWithoutDelegatedIdentityIsDeniedWithoutHttpCall() {
        McpTool.ToolResult result = mcpClient.invoke(
                new McpTool.ToolCall("get_booking_status", Map.of("bookingId", "123"), null),
                "unlinked-user",
                UUID.randomUUID());

        assertThat(result.success()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("Identity required for personal data");
        assertThat(requestCount.get()).isZero();
    }

    @Test
    void disallowedToolIsRejectedBeforeHttpCall() {
        McpTool.ToolResult result = mcpClient.invoke(
                new McpTool.ToolCall("delete_booking", Map.of(), "Bearer user-jwt-token"),
                "client-1",
                UUID.randomUUID());

        assertThat(result.success()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("Tool not available");
        assertThat(requestCount.get()).isZero();
        assertThat(mcpClient.getAuditLog()).hasSize(1);
        assertThat(mcpClient.getAuditLog().getFirst().allowed()).isFalse();
    }

    @Test
    void downstreamErrorAndTimeoutReturnGracefulFallback() {
        statusCodeOverride.set(500);
        McpTool.ToolResult errorResult = mcpClient.invoke(
                new McpTool.ToolCall("search_public_events", Map.of(), null),
                "client-1",
                UUID.randomUUID());
        assertThat(errorResult.success()).isFalse();
        assertThat(errorResult.errorMessage()).isEqualTo("Tool temporarily unavailable");

        statusCodeOverride.set(200);
        delayMs.set(800);
        McpTool.ToolResult timeoutResult = mcpClient.invoke(
                new McpTool.ToolCall("search_public_events", Map.of(), null),
                "client-1",
                UUID.randomUUID());
        assertThat(timeoutResult.success()).isFalse();
        assertThat(timeoutResult.errorMessage()).isEqualTo("Tool temporarily unavailable");
    }
}
