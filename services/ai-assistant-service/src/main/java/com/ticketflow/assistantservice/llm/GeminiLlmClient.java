package com.ticketflow.assistantservice.llm;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * TF-029 — Client LLM Google Gemini (/models/{model}:generateContent).
 *
 * <p>Actif lorsque {@code ticketflow.assistant.llm.provider=gemini}.
 * Supporte le texte, la compréhension audio multimodale (Telegram voice)
 * et le repli automatique vers {@link StubLlmClient} en cas d'erreur,
 * de quota (429), de timeout ou de clé absente.
 */
@Component
@ConditionalOnProperty(
        name = "ticketflow.assistant.llm.provider",
        havingValue = "gemini")
public class GeminiLlmClient implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(GeminiLlmClient.class);

    private static final String AUDIO_FALLBACK_REPLY =
            "Le service de compréhension vocale est temporairement indisponible. " +
            "Veuillez réessayer ou envoyer votre demande par écrit.";

    private static final String SYSTEM_PROMPT = """
            You are the TicketFlow AI assistant. Help users discover public events and check their bookings.
            Never claim to perform payments, cancellations, or mutations.
            Available read-only MCP tools:
            - search_public_events: search published events (optional arguments: "q", "city"). IMPORTANT: NEVER put generic words like "concert", "concerts", "event", "events", "spectacle", "festival" in "q"; only set "q" if the user names a specific artist or event title. When a city is mentioned, normalize accents (e.g., "Tetouan" instead of "Tétouan").
            - get_public_event: get public details of a single event (argument: "eventId")
            - get_my_bookings: list the authenticated user's bookings (no required arguments)
            - get_booking_status: check the status of a specific booking (argument: "bookingId")

            Always respond strictly with valid JSON matching:
            {"tool": string|null, "arguments": object, "reply": string}
            Write "reply" in the user's language (French if the user writes/speaks French, etc.).
            If no tool is needed, set "tool" to null and "arguments" to {}.
            """;

    private final RestClient restClient;
    private final String model;
    private final String apiKey;
    private final ObjectMapper objectMapper;
    private final StubLlmClient fallbackStub;

    public GeminiLlmClient(
            @Value("${ticketflow.assistant.llm.gemini.base-url:https://generativelanguage.googleapis.com/v1beta}") String baseUrl,
            @Value("${ticketflow.assistant.llm.gemini.api-key:}") String apiKey,
            @Value("${ticketflow.assistant.llm.gemini.model:gemini-3.5-flash-lite}") String model,
            @Value("${ticketflow.assistant.llm.gemini.connect-timeout-ms:2000}") long connectTimeoutMs,
            @Value("${ticketflow.assistant.llm.gemini.read-timeout-ms:8000}") long readTimeoutMs) {
        this.model = (model == null || model.isBlank()) ? "gemini-2.5-flash" : model.trim();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.objectMapper = new ObjectMapper();
        this.fallbackStub = new StubLlmClient();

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
        if (apiKey.isBlank()) {
            log.debug("Gemini API key not configured; delegating to StubLlmClient");
            return fallbackStub.complete(turns, userInput);
        }

        try {
            List<Map<String, Object>> contents = new ArrayList<>();
            if (turns != null) {
                for (LlmMessage turn : turns) {
                    String role = "assistant".equalsIgnoreCase(turn.role()) ? "model" : "user";
                    contents.add(Map.of("role", role, "parts", List.of(Map.of("text", turn.content()))));
                }
            }
            contents.add(Map.of("role", "user", "parts", List.of(Map.of(
                    "text", userInput != null ? userInput : ""))));

            Map<String, Object> payload = buildGenerateContentPayload(SYSTEM_PROMPT, contents, "application/json", 0.2);
            String rawText = callGenerateContent(payload);
            return parseStructuredResponse(rawText);
        } catch (Exception ex) {
            log.warn("Gemini text completion failed; falling back to StubLlmClient errorType={}",
                    ex.getClass().getSimpleName());
            return fallbackStub.complete(turns, userInput);
        }
    }

    @Override
    public LlmResponse completeAudio(byte[] audioBytes, String mimeType) {
        if (apiKey.isBlank() || audioBytes == null || audioBytes.length == 0) {
            return LlmResponse.text(AUDIO_FALLBACK_REPLY);
        }

        try {
            String safeMime = (mimeType != null && !mimeType.isBlank()) ? mimeType.trim() : "audio/ogg";
            String base64Audio = Base64.getEncoder().encodeToString(audioBytes);

            List<Map<String, Object>> parts = List.of(
                    Map.of("inline_data", Map.of("mime_type", safeMime, "data", base64Audio)),
                    Map.of("text", "Écoute ce message vocal et réponds au format JSON demandé.")
            );
            List<Map<String, Object>> contents = List.of(Map.of("role", "user", "parts", parts));

            Map<String, Object> payload = buildGenerateContentPayload(SYSTEM_PROMPT, contents, "application/json", 0.2);
            String rawText = callGenerateContent(payload);
            return parseStructuredResponse(rawText);
        } catch (Exception ex) {
            log.warn("Gemini audio completion failed errorType={}", ex.getClass().getSimpleName());
            return LlmResponse.text(AUDIO_FALLBACK_REPLY);
        }
    }

    @Override
    public String summarizeToolResult(String userQuery, String toolName, Object toolData, String fallbackFormatted) {
        if (apiKey.isBlank() || toolData == null) {
            return fallbackFormatted;
        }

        try {
            String toolJson = objectMapper.writeValueAsString(toolData);
            String prompt = """
                    User request: %s
                    MCP tool called: %s
                    Tool result (JSON): %s

                    Synthesize a clear, friendly, complete answer in a single consistent language:
                    - If the user wrote in French or Latin-script Darija, reply in clear, natural French.
                    - If the user wrote in Arabic script or English, reply in that same language.
                    - NEVER mix Arabic script and Latin script in the same message.
                    - NEVER use Markdown syntax (no **, no *, no #). Use plain text with "•" bullets and line breaks.
                    - List ALL matching items concisely with title, city, date, price in MAD, and availability.
                    - Do not invent data not in the tool result.
                    """.formatted(userQuery != null ? userQuery : "", toolName, toolJson);

            List<Map<String, Object>> contents = List.of(
                    Map.of("role", "user", "parts", List.of(Map.of("text", prompt)))
            );
            Map<String, Object> payload = buildGenerateContentPayload(null, contents, null, 0.3);
            String summary = callGenerateContent(payload);
            return (summary != null && !summary.isBlank()) ? summary.trim() : fallbackFormatted;
        } catch (Exception ex) {
            log.warn("Gemini summarizeToolResult failed; using fallback errorType={}", ex.getClass().getSimpleName());
            return fallbackFormatted;
        }
    }

    private Map<String, Object> buildGenerateContentPayload(
            String systemPrompt,
            List<Map<String, Object>> contents,
            String responseMimeType,
            double temperature) {
        Map<String, Object> payload = new LinkedHashMap<>();
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            payload.put("system_instruction", Map.of("parts", List.of(Map.of("text", systemPrompt))));
        }
        payload.put("contents", contents);

        Map<String, Object> generationConfig = new LinkedHashMap<>();
        generationConfig.put("temperature", temperature);
        if (responseMimeType != null && !responseMimeType.isBlank()) {
            generationConfig.put("responseMimeType", responseMimeType);
        }
        payload.put("generationConfig", generationConfig);
        return payload;
    }

    private String callGenerateContent(Map<String, Object> payload) {
        String responseJson = restClient.post()
                .uri("/models/{model}:generateContent", model)
                .header("x-goog-api-key", apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .body(String.class);

        if (responseJson == null || responseJson.isBlank()) {
            throw new IllegalStateException("Empty response from Gemini");
        }

        JsonNode root = objectMapper.readTree(responseJson);
        JsonNode candidates = root.path("candidates");
        if (!candidates.isArray() || candidates.isEmpty()) {
            throw new IllegalStateException("No candidates in Gemini response");
        }
        JsonNode parts = candidates.get(0).path("content").path("parts");
        if (!parts.isArray() || parts.isEmpty()) {
            throw new IllegalStateException("No content parts in Gemini response");
        }
        String text = parts.get(0).path("text").asText("");
        if (text.isBlank()) {
            throw new IllegalStateException("Blank text in Gemini response");
        }
        return text;
    }

    private LlmResponse parseStructuredResponse(String rawText) {
        String cleaned = stripMarkdownFences(rawText);
        JsonNode node = objectMapper.readTree(cleaned);

        String tool = node.has("tool") && !node.get("tool").isNull()
                ? node.get("tool").asText("")
                : "";
        String reply = node.has("reply") && !node.get("reply").isNull()
                ? node.get("reply").asText("")
                : "";

        Map<String, Object> arguments = Map.of();
        if (node.has("arguments") && node.get("arguments").isObject()) {
            arguments = objectMapper.convertValue(node.get("arguments"), new TypeReference<>() {});
        }

        if (!tool.isBlank() && !"null".equalsIgnoreCase(tool.trim())) {
            String safeReply = reply.isBlank() ? "Je consulte les informations demandées." : reply;
            return LlmResponse.withTool(safeReply, tool.trim(), arguments);
        }

        if (reply.isBlank()) {
            throw new IllegalStateException("Blank reply in Gemini JSON response");
        }
        return LlmResponse.text(reply);
    }

    private static String stripMarkdownFences(String raw) {
        String trimmed = raw.trim();
        if (trimmed.startsWith("```")) {
            int firstNewline = trimmed.indexOf('\n');
            if (firstNewline > 0) {
                trimmed = trimmed.substring(firstNewline + 1);
            }
            if (trimmed.endsWith("```")) {
                trimmed = trimmed.substring(0, trimmed.length() - 3);
            }
        }
        return trimmed.trim();
    }
}
