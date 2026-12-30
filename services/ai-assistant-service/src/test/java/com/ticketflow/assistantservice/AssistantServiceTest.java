package com.ticketflow.assistantservice;

import com.ticketflow.assistantservice.ai.SpringAiAssistant;
import com.ticketflow.assistantservice.dto.AssistantRequest;
import com.ticketflow.assistantservice.dto.AssistantResponse;
import com.ticketflow.assistantservice.llm.LlmClient;
import com.ticketflow.assistantservice.mcp.McpClient;
import com.ticketflow.assistantservice.mcp.McpHttpGateway;
import com.ticketflow.assistantservice.mcp.McpTool;
import com.ticketflow.assistantservice.model.ConversationSessionStore;
import com.ticketflow.assistantservice.service.AssistantService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * TF-029 — Tests unitaires d'AssistantService.
 * Vérifie : session TTL, appel outil, refus outil hors scope,
 * repli LLM, repli MCP, reset session.
 */
@ExtendWith(MockitoExtension.class)
class AssistantServiceTest {

    @Mock LlmClient llmClient;
    @Mock McpClient mcpClient;

    private ChatMemory chatMemory;
    private ConversationSessionStore sessionStore;
    private AssistantService service;

    @BeforeEach
    void setUp() {
        chatMemory = MessageWindowChatMemory.builder().maxMessages(10).build();
        sessionStore = new ConversationSessionStore(600, chatMemory);
        service = new AssistantService(sessionStore, llmClient, mcpClient, chatMemory,
                new StaticListableBeanFactory().getBeanProvider(SpringAiAssistant.class));
    }

    // =========================================================================
    // 1. Réponse texte sans outil
    // =========================================================================

    @Test
    void textResponseWithoutToolIsReturnedDirectly() {
        when(llmClient.complete(anyList(), anyString()))
                .thenReturn(LlmClient.LlmResponse.text("Bonjour, comment puis-je vous aider ?"));

        AssistantResponse response = service.chat(
                new AssistantRequest("Bonjour", null),
                "user-sub-1", "Bearer token-1", UUID.randomUUID());

        assertThat(response.reply()).isEqualTo("Bonjour, comment puis-je vous aider ?");
        assertThat(response.toolUsed()).isFalse();
        assertThat(response.sessionId()).isNotBlank();
        verify(mcpClient, never()).invoke(any(), anyString(), any());
    }

    // =========================================================================
    // 2. LLM suggère un outil → MCP appelé → réponse enrichie
    // =========================================================================

    @Test
    void whenLlmSuggestsToolMcpIsInvokedAndResponseIsEnriched() {
        when(llmClient.complete(anyList(), anyString()))
                .thenReturn(LlmClient.LlmResponse.withTool("Voici les événements.", "search_public_events"));
        when(mcpClient.invoke(any(), anyString(), any()))
                .thenReturn(McpTool.ToolResult.ok("search_public_events", List.of("Concert A", "Festival B")));

        AssistantResponse response = service.chat(
                new AssistantRequest("Quels événements sont disponibles ?", null),
                "user-sub-2", "Bearer token-2", UUID.randomUUID());

        assertThat(response.toolUsed()).isTrue();
        assertThat(response.toolName()).isEqualTo("search_public_events");
        assertThat(response.reply()).contains("Voici les événements.");
        assertThat(response.reply()).contains("Concert A");
    }

    // =========================================================================
    // 3. Outil refusé par McpClient (hors allowlist) → réponse de repli
    // =========================================================================

    @Test
    void whenMcpDeniesToolFallbackReplyIsReturned() {
        when(llmClient.complete(anyList(), anyString()))
                .thenReturn(LlmClient.LlmResponse.withTool("Je cherche…", "delete_booking"));
        when(mcpClient.invoke(any(), anyString(), any()))
                .thenReturn(McpTool.ToolResult.error("delete_booking", "Tool not available"));

        AssistantResponse response = service.chat(
                new AssistantRequest("Supprime ma réservation", null),
                "user-sub-3", "Bearer token-3", UUID.randomUUID());

        assertThat(response.toolUsed()).isFalse();
        assertThat(response.reply()).contains("indisponible");
    }

    // =========================================================================
    // 4. LLM indisponible → réponse de repli sans exception
    // =========================================================================

    @Test
    void llmFailureReturnsGracefulFallback() {
        when(llmClient.complete(anyList(), anyString()))
                .thenThrow(new RuntimeException("LLM unreachable"));

        AssistantResponse response = service.chat(
                new AssistantRequest("Quelque chose", null),
                "user-sub-4", "Bearer token-4", UUID.randomUUID());

        assertThat(response.reply()).contains("difficulté temporaire");
        assertThat(response.toolUsed()).isFalse();
    }

    // =========================================================================
    // 5. Session TTL — même sessionId donne le même contexte
    // =========================================================================

    @Test
    void sameSessionIdPreservesConversationContext() {
        when(llmClient.complete(anyList(), anyString()))
                .thenReturn(LlmClient.LlmResponse.text("Tour 1"))
                .thenReturn(LlmClient.LlmResponse.text("Tour 2"));

        String sessionId = UUID.randomUUID().toString();

        AssistantResponse r1 = service.chat(
                new AssistantRequest("Message 1", sessionId),
                "user-sub-5", "Bearer tok", UUID.randomUUID());

        AssistantResponse r2 = service.chat(
                new AssistantRequest("Message 2", sessionId),
                "user-sub-5", "Bearer tok", UUID.randomUUID());

        assertThat(r1.sessionId()).isEqualTo(r2.sessionId());
        verify(llmClient).complete(List.of(
                new LlmClient.LlmMessage("user", "Message 1"),
                new LlmClient.LlmMessage("assistant", "Tour 1")), "Message 2");
    }

    // =========================================================================
    // 6. Reset de session — purge le contexte
    // =========================================================================

    @Test
    void resetPurgesSessionContext() {
        when(llmClient.complete(anyList(), anyString()))
                .thenReturn(LlmClient.LlmResponse.text("OK"));

        String sessionId = UUID.randomUUID().toString();
        service.chat(new AssistantRequest("Premier message", sessionId),
                "user-sub-6", "Bearer tok", UUID.randomUUID());
        String conversationId = sessionStore.getOrCreate(sessionId, "user-sub-6").conversationId();
        assertThat(chatMemory.get(conversationId)).hasSize(2);

        // Un autre utilisateur ne peut pas purger la session
        service.resetSession(sessionId, "someone-else");
        assertThat(chatMemory.get(conversationId)).hasSize(2);

        // Reset
        service.resetSession(sessionId, "user-sub-6");

        // La session est vide après reset
        var session = sessionStore.getOrCreate(sessionId, "user-sub-6");
        assertThat(chatMemory.get(conversationId)).isEmpty();
        assertThat(session.isReset()).isTrue();
    }

    @Test
    void expiredSessionsLoseTheirMemory() {
        ConversationSessionStore expiring = new ConversationSessionStore(-1, chatMemory);
        String conversationId = expiring.getOrCreate("old", "user-sub-8").conversationId();
        chatMemory.add(conversationId, new org.springframework.ai.chat.messages.UserMessage("ancien"));

        expiring.evictExpired();

        assertThat(chatMemory.get(conversationId)).isEmpty();
    }

    // =========================================================================
    // 7. MCP timeout → réponse de repli sans exception
    // =========================================================================

    @Test
    void mcpTimeoutReturnsFallbackWithoutException() {
        when(llmClient.complete(anyList(), anyString()))
                .thenReturn(LlmClient.LlmResponse.withTool("Consultation…", "get_my_bookings"));
        when(mcpClient.invoke(any(), anyString(), any()))
                .thenReturn(McpTool.ToolResult.error("get_my_bookings", "Tool temporarily unavailable"));

        AssistantResponse response = service.chat(
                new AssistantRequest("Mes réservations ?", null),
                "user-sub-7", "Bearer tok", UUID.randomUUID());

        assertThat(response.toolUsed()).isFalse();
        assertThat(response.reply()).isNotBlank();
    }
}
