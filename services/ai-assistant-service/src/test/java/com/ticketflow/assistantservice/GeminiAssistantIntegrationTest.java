package com.ticketflow.assistantservice;

import com.sun.net.httpserver.HttpServer;
import com.ticketflow.assistantservice.dto.AssistantRequest;
import com.ticketflow.assistantservice.dto.AssistantResponse;
import com.ticketflow.assistantservice.dto.Recommendations;
import com.ticketflow.assistantservice.mcp.McpHttpGateway;
import com.ticketflow.assistantservice.service.AssistantService;
import com.ticketflow.assistantservice.telegram.TelegramBotClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Contexte complet avec la vraie auto-configuration Spring AI, face à un faux serveur Gemini local. */
@SpringBootTest(properties = {
        "spring.cloud.config.enabled=false",
        "eureka.client.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:assistant-gemini-test;DB_CLOSE_DELAY=-1",
        "ticketflow.assistant.llm.provider=gemini",
        "spring.ai.google.genai.api-key=test-key",
        "ticketflow.assistant.telegram.webhook-secret=test-secret"
})
@AutoConfigureMockMvc
class GeminiAssistantIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final UUID EVENT = UUID.fromString("eb98ebff-c499-408a-a4f2-23d82a338931");
    private static final Queue<String> replies = new ConcurrentLinkedQueue<>();
    private static final List<String> requests = new CopyOnWriteArrayList<>();
    private static final List<String> apiKeys = new CopyOnWriteArrayList<>();
    private static HttpServer gemini;

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        Clock testClock() {
            return Clock.fixed(Instant.parse("2027-01-10T10:00:00Z"), ZoneId.of("UTC"));
        }
    }

    @Autowired
    private AssistantService assistant;
    @Autowired
    private MockMvc mvc;
    @MockitoBean
    private McpHttpGateway mcp;
    @MockitoBean
    private TelegramBotClient telegram;
    @MockitoBean
    private JwtDecoder jwtDecoder;

    @DynamicPropertySource
    static void startGemini(DynamicPropertyRegistry properties) throws IOException {
        gemini = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        gemini.createContext("/", exchange -> {
            requests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            apiKeys.add(String.valueOf(exchange.getRequestHeaders().getFirst("x-goog-api-key")));
            String reply = replies.poll();
            byte[] body = (reply == null ? "{\"error\":{\"code\":429,\"message\":\"quota\"}}" : reply)
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(reply == null ? 429 : 200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        gemini.start();
        properties.add("ticketflow.assistant.llm.gemini.base-url",
                () -> "http://127.0.0.1:" + gemini.getAddress().getPort());
    }

    @AfterAll
    static void stopGemini() {
        gemini.stop(0);
    }

    @BeforeEach
    void reset() {
        replies.clear();
        requests.clear();
        apiKeys.clear();
        when(mcp.call(eq("search_public_events"), any(), isNull())).thenReturn(Map.of("data", Map.of(
                "content", List.of(Map.of("id", EVENT.toString(), "title", "Jazz à Tetouan",
                        "startsAt", "2027-02-01T20:00:00Z")))));
    }

    @Test
    void modelCallsAToolAndNeverReceivesTheToken() {
        toolCall("search_public_events", Map.of("city", "Tetouan"));
        text("Il y a Jazz à Tetouan.");

        AssistantResponse response = chat("Des concerts à Tetouan ?", "tool-session", "alice");

        assertThat(response.reply()).isEqualTo("Il y a Jazz à Tetouan.");
        assertThat(response.toolUsed()).isTrue();
        assertThat(response.toolName()).isEqualTo("search_public_events");
        assertThat(requests).hasSize(2);
        assertThat(requests.getFirst()).contains("2027-01-10", "get_booking_status", "\"temperature\":0.2");
        assertThat(requests.getLast()).contains("Jazz à Tetouan", EVENT.toString());
        assertThat(requests).allSatisfy(body -> assertThat(body).doesNotContain("secret-token", "alice"));
        assertThat(apiKeys).containsOnly("test-key");
    }

    @Test
    void memoryBelongsToOneUserAndOneSessionAndIsClearedOnReset() {
        text("Enchanté");
        chat("Je préfère le jazz {vraiment}", "memory-a", "alice");
        text("Oui");
        chat("Tu te souviens ?", "memory-a", "alice");
        assertThat(requests.getLast()).contains("Je préfère le jazz {vraiment}", "Enchanté");

        text("Non");
        chat("Et moi ?", "memory-b", "bob");
        assertThat(requests.getLast()).doesNotContain("jazz {vraiment}");
        assertThatThrownBy(() -> chat("Et ici ?", "memory-a", "bob")).isInstanceOf(IllegalArgumentException.class);

        assistant.resetSession("memory-a", "alice");
        text("Bonjour");
        chat("On reprend", "memory-a", "alice");
        assertThat(requests.getLast()).doesNotContain("jazz {vraiment}");
    }

    @Test
    void recommendationsDropInventedAndDuplicateEvents() {
        toolCall("search_public_events", Map.of());
        text("""
                {"picks":[{"eventId":"%1$s","title":"Titre modifié","reason":"Du jazz"},
                          {"eventId":"%1$s","title":"Doublon","reason":"Encore"},
                          {"eventId":"%2$s","title":"Inventé","reason":"Faux"}]}
                """.formatted(EVENT, UUID.randomUUID()));

        Recommendations result = assistant.recommend("du jazz", "alice", "Bearer secret-token", UUID.randomUUID());

        assertThat(result.picks()).containsExactly(new Recommendations.Pick(EVENT, "Jazz à Tetouan", "Du jazz"));
    }

    @Test
    void invalidStructuredOutputIsCorrectedByTheModel() {
        toolCall("search_public_events", Map.of());
        text("Voici mes idées");
        text("{\"picks\":[{\"eventId\":\"%s\",\"title\":\"Jazz\",\"reason\":\"Du jazz\"}]}".formatted(EVENT));

        assertThat(assistant.recommend("du jazz", "alice", "Bearer secret-token", UUID.randomUUID()).picks())
                .hasSize(1);
        assertThat(requests).hasSize(3);
    }

    @Test
    void failingToolIsExplainedToTheModelWithoutTechnicalDetail() {
        when(mcp.call(eq("search_public_events"), any(), isNull())).thenThrow(new IllegalStateException("hunter2"));
        toolCall("search_public_events", Map.of());
        text("Le catalogue est indisponible.");

        AssistantResponse response = chat("Quels événements ?", "tool-failure", "alice");

        assertThat(response.reply()).isEqualTo("Le catalogue est indisponible.");
        assertThat(response.toolUsed()).isFalse();
        assertThat(requests.getLast()).contains("momentanément indisponible").doesNotContain("hunter2");

        toolCall("get_public_event", Map.of("eventId", "pas-un-uuid"));
        text("Identifiant invalide.");
        assertThat(chat("Et celui-ci ?", "tool-failure", "alice").reply()).isEqualTo("Identifiant invalide.");
        assertThat(requests.getLast()).contains("Arguments invalides");
    }

    @Test
    void providerFailureFallsBackForChatAndReturns503ForRecommendations() {
        AssistantResponse response = chat("Quels événements ?", "failure", "alice");

        assertThat(response.toolName()).isEqualTo("search_public_events");
        assertThat(response.reply()).contains("Jazz à Tetouan").doesNotContain("quota");
        assertThat(requests).as("pas de relance sur quota dépassé").hasSize(1);
        assertThatThrownBy(() -> assistant.recommend("du jazz", "alice", "Bearer t", UUID.randomUUID()))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
                    assertThat(ex.getStatusCode().value()).isEqualTo(503);
                    assertThat(ex.getMessage()).doesNotContain("quota");
                });
    }

    @Test
    void telegramLinksAnAccountThenAnswersAVoiceMessage() throws Exception {
        // Chat non lié : l'outil personnel est refusé et l'utilisateur est invité à lier son compte.
        toolCall("get_my_bookings", Map.of());
        text("Je ne peux pas.");
        webhook(1, "\"text\":\"Mes réservations ?\"")
                .andExpect(jsonPath("$.linked").value(false))
                .andExpect(jsonPath("$.toolUsed").value(false))
                .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.containsString("/link")));
        assertThat(requests).hasSize(2);
        assertThat(requests.getLast()).contains("lier son compte TicketFlow");

        String link = mvc.perform(post("/api/v1/assistant/telegram/link")
                        .with(jwt().jwt(token -> token.subject("telegram-user").tokenValue("secret-token"))
                                .authorities(new SimpleGrantedAuthority("ROLE_CLIENT"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        webhook(2, "\"text\":\"/link " + JSON.readTree(link).get("code").asString() + "\"")
                .andExpect(jsonPath("$.linked").value(true));

        byte[] audio = "fake-ogg".getBytes(StandardCharsets.UTF_8);
        when(telegram.downloadVoice(eq("voice-1"), anyLong())).thenReturn(Optional.of(audio));
        when(mcp.call(eq("get_my_bookings"), any(), eq("Bearer secret-token"))).thenReturn(Map.of("data",
                List.of(Map.of("id", UUID.randomUUID().toString(), "eventTitle", "Jazz", "quantity", 1))));
        requests.clear();
        toolCall("get_my_bookings", Map.of());
        text("Vous avez une réservation.");
        String voice = "\"voice\":{\"file_id\":\"voice-1\",\"duration\":3,\"mime_type\":\"audio/ogg\"}";
        webhook(3, voice)
                .andExpect(jsonPath("$.linked").value(true))
                .andExpect(jsonPath("$.toolName").value("get_my_bookings"))
                .andExpect(jsonPath("$.reply").value("Vous avez une réservation."));
        String encoded = Base64.getEncoder().encodeToString(audio);
        assertThat(requests.getFirst()).contains("audio/ogg", encoded);

        // Le tour suivant connaît la réponse mais ne renvoie pas l'audio.
        text("De rien");
        webhook(4, "\"text\":\"Merci\"").andExpect(jsonPath("$.reply").value("De rien"));
        assertThat(requests.getLast()).contains("[Message vocal]", "Vous avez une réservation.")
                .doesNotContain(encoded);

        // Gemini en panne : message clair, sans erreur technique.
        webhook(5, voice).andExpect(jsonPath("$.reply").value(
                org.hamcrest.Matchers.containsString("compréhension vocale est temporairement indisponible")));
    }

    private org.springframework.test.web.servlet.ResultActions webhook(int updateId, String content)
            throws Exception {
        return mvc.perform(post("/api/v1/assistant/telegram/webhook")
                        .header("X-Telegram-Bot-Api-Secret-Token", "test-secret")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"update_id\":%d,\"message\":{\"chat\":{\"id\":77},%s}}"
                                .formatted(updateId, content)))
                .andExpect(status().isOk());
    }

    private AssistantResponse chat(String message, String sessionId, String subject) {
        return assistant.chat(new AssistantRequest(message, sessionId), subject, "Bearer secret-token",
                UUID.randomUUID());
    }

    private static void text(String text) {
        reply(Map.of("text", text));
    }

    private static void toolCall(String name, Map<String, Object> arguments) {
        reply(Map.of("functionCall", Map.of("name", name, "args", arguments)));
    }

    private static void reply(Map<String, Object> part) {
        replies.add(JSON.writeValueAsString(Map.of(
                "modelVersion", "test",
                "candidates", List.of(Map.of(
                        "finishReason", "STOP",
                        "content", Map.of("role", "model", "parts", List.of(part)))))));
    }
}
