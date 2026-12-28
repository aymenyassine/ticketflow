package com.ticketflow.assistantservice.llm;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * TF-029 — Client LLM compatible OpenAI (/chat/completions).
 *
 * <p>Actif lorsque {@code ticketflow.assistant.llm.provider=openai}.
 * Le LLM peut suggérer un outil via tool_calls ; l'application reste seule
 * autorité pour décider de son exécution via {@code McpClient}.
 */
@Component
@ConditionalOnProperty(
        name = "ticketflow.assistant.llm.provider",
        havingValue = "openai")
public class OpenAiCompatibleLlmClient implements LlmClient {

    private static final String SYSTEM_PROMPT =
            "You are the TicketFlow assistant. Help users find public events and check their bookings. " +
            "Suggest read-only tools only when relevant. Never claim to perform payments or mutations.";

    private final RestClient restClient;
    private final String model;
    private final String apiKey;

    public OpenAiCompatibleLlmClient(
            @Value("${ticketflow.assistant.llm.openai.base-url:https://api.openai.com/v1}") String baseUrl,
            @Value("${ticketflow.assistant.llm.openai.api-key:}") String apiKey,
            @Value("${ticketflow.assistant.llm.openai.model:gpt-4o-mini}") String model,
            @Value("${ticketflow.assistant.llm.openai.connect-timeout-ms:2000}") long connectTimeoutMs,
            @Value("${ticketflow.assistant.llm.openai.read-timeout-ms:10000}") long readTimeoutMs) {
        this.model = model;
        this.apiKey = apiKey;
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofMillis(connectTimeoutMs));
        requestFactory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    @Override
    public LlmResponse complete(List<LlmMessage> turns, String userInput) {
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", SYSTEM_PROMPT));
        if (turns != null) {
            for (LlmMessage turn : turns) {
                messages.add(Map.of("role", turn.role(), "content", turn.content()));
            }
        }
        messages.add(Map.of("role", "user", "content", userInput != null ? userInput : ""));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("messages", messages);
        payload.put("tools", toolDefinitions());

        RestClient.RequestBodySpec spec = restClient.post()
                .uri("/chat/completions")
                .contentType(MediaType.APPLICATION_JSON);
        if (apiKey != null && !apiKey.isBlank()) {
            spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey);
        }

        ChatCompletionResponse response = spec.body(payload)
                .retrieve()
                .body(ChatCompletionResponse.class);

        if (response == null || response.choices() == null || response.choices().isEmpty()) {
            throw new IllegalStateException("Empty response from OpenAI-compatible provider");
        }

        ChoiceMessage msg = response.choices().getFirst().message();
        if (msg == null) {
            throw new IllegalStateException("Missing message in OpenAI-compatible response");
        }

        if (msg.tool_calls() != null && !msg.tool_calls().isEmpty()) {
            ToolCall call = msg.tool_calls().getFirst();
            if (call.function() != null && call.function().name() != null && !call.function().name().isBlank()) {
                String text = (msg.content() != null && !msg.content().isBlank())
                        ? msg.content()
                        : "Je consulte les informations demandées.";
                return LlmResponse.withTool(text, call.function().name());
            }
        }

        String text = msg.content() != null ? msg.content() : "";
        if (text.isBlank()) {
            throw new IllegalStateException("Blank content from OpenAI-compatible provider");
        }
        return LlmResponse.text(text);
    }

    private static List<Map<String, Object>> toolDefinitions() {
        return List.of(
                toolDef("search_public_events", "Search published public events."),
                toolDef("get_public_event", "Retrieve public details for a published event."),
                toolDef("get_my_bookings", "List bookings belonging to the authenticated customer."),
                toolDef("get_booking_status", "Retrieve the status of a specific customer booking.")
        );
    }

    private static Map<String, Object> toolDef(String name, String description) {
        return Map.of(
                "type", "function",
                "function", Map.of(
                        "name", name,
                        "description", description,
                        "parameters", Map.of("type", "object", "properties", Map.of())
                )
        );
    }

    record ChatCompletionResponse(List<Choice> choices) {}

    record Choice(ChoiceMessage message) {}

    record ChoiceMessage(String role, String content, List<ToolCall> tool_calls) {}

    record ToolCall(String id, String type, ToolFunction function) {}

    record ToolFunction(String name, String arguments) {}
}
