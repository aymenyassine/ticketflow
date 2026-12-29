package com.ticketflow.assistantservice.service;

import com.ticketflow.assistantservice.dto.AssistantRequest;
import com.ticketflow.assistantservice.dto.AssistantResponse;
import com.ticketflow.assistantservice.llm.LlmClient;
import com.ticketflow.assistantservice.llm.LlmClient.LlmMessage;
import com.ticketflow.assistantservice.llm.LlmClient.LlmResponse;
import com.ticketflow.assistantservice.mcp.McpClient;
import com.ticketflow.assistantservice.mcp.McpTool;
import com.ticketflow.assistantservice.model.ConversationSession;
import com.ticketflow.assistantservice.model.ConversationSession.ConversationTurn;
import com.ticketflow.assistantservice.model.ConversationSessionStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * TF-029 — Orchestre le dialogue : session TTL → LLM → politique MCP → réponse.
 *
 * <p>Règles de sécurité respectées :
 * <ul>
 *   <li>Le LLM suggère un outil, l'application décide de l'appeler.</li>
 *   <li>Les données personnelles exigent une identité déléguée valide.</li>
 *   <li>Aucun token, donnée de paiement ou prompt complet n'est persisté.</li>
 *   <li>Panne LLM ou MCP → réponse de repli, jamais d'exception visible.</li>
 * </ul>
 */
@Service
public class AssistantService {

    private static final Logger log = LoggerFactory.getLogger(AssistantService.class);

    private static final String FALLBACK_LLM =
            "Je rencontre une difficulté temporaire. Veuillez réessayer dans un instant.";
    private static final String FALLBACK_MCP =
            "Je n'ai pas pu récupérer les données demandées. L'outil est temporairement indisponible.";

    private final ConversationSessionStore sessionStore;
    private final LlmClient llmClient;
    private final McpClient mcpClient;

    public AssistantService(
            ConversationSessionStore sessionStore,
            LlmClient llmClient,
            McpClient mcpClient) {
        this.sessionStore = sessionStore;
        this.llmClient    = llmClient;
        this.mcpClient    = mcpClient;
    }

    // =========================================================================
    // Point d'entrée principal
    // =========================================================================

    /**
     * Traite un message utilisateur dans le contexte de sa session.
     *
     * @param request       Message + sessionId optionnel
     * @param ownerSubject  Subject JWT de l'utilisateur
     * @param bearerToken   Token à déléguer aux outils personnels MCP
     * @param correlationId Identifiant de corrélation pour l'audit
     */
    public AssistantResponse chat(
            AssistantRequest request,
            String ownerSubject,
            String bearerToken,
            UUID correlationId) {

        ConversationSession session = sessionStore.getOrCreate(request.sessionId(), ownerSubject);
        LlmResponse llmResponse = callLlmWithFallback(session, request.message());
        return processLlmResponse(session, request.message(), llmResponse, ownerSubject, bearerToken, correlationId);
    }

    /**
     * Traite un message vocal (audio) dans le contexte de la session de l'utilisateur.
     */
    public AssistantResponse chatAudio(
            byte[] audioBytes,
            String mimeType,
            String sessionId,
            String ownerSubject,
            String bearerToken,
            UUID correlationId) {

        ConversationSession session = sessionStore.getOrCreate(sessionId, ownerSubject);
        LlmResponse llmResponse = callLlmAudioWithFallback(session, audioBytes, mimeType);
        return processLlmResponse(session, "[Message vocal]", llmResponse, ownerSubject, bearerToken, correlationId);
    }

    // =========================================================================
    // Reset de session
    // =========================================================================

    /**
     * Purge le contexte de la session à la demande de l'utilisateur.
     */
    public void resetSession(String sessionId, String ownerSubject) {
        sessionStore.reset(sessionId, ownerSubject);
        log.info("Session reset sessionId={} actor={}", sessionId, ownerSubject);
    }

    public void evictSession(String sessionId) {
        sessionStore.evict(sessionId);
    }

    public void evictSessionsForOwner(String ownerSubject) {
        sessionStore.evictForOwner(ownerSubject);
    }

    // =========================================================================
    // Helpers privés
    // =========================================================================

    private AssistantResponse processLlmResponse(
            ConversationSession session,
            String userTurnLabel,
            LlmResponse llmResponse,
            String ownerSubject,
            String bearerToken,
            UUID correlationId) {

        String finalReply;
        boolean toolUsed = false;
        String toolName = null;

        if (llmResponse.toolSuggested()) {
            toolName = llmResponse.suggestedTool();
            Map<String, Object> args = llmResponse.arguments() != null ? llmResponse.arguments() : Map.of();
            McpTool.ToolResult toolResult = mcpClient.invoke(
                    new McpTool.ToolCall(toolName, args, bearerToken),
                    ownerSubject,
                    correlationId);

            if (toolResult.success()) {
                String fallbackFormatted = buildReplyWithToolData(llmResponse.text(), toolName, toolResult.data());
                String summarized = llmClient.summarizeToolResult(
                        userTurnLabel, toolName, toolResult.data(), fallbackFormatted);
                finalReply = (summarized != null && !summarized.isBlank()) ? summarized : fallbackFormatted;
                toolUsed = true;
            } else {
                finalReply = toolResult.errorMessage() != null
                        && toolResult.errorMessage().contains("not available")
                        ? FALLBACK_MCP
                        : toolResult.errorMessage();
                toolName = null;
            }
        } else {
            finalReply = llmResponse.text();
        }

        session.addTurn(ConversationTurn.user(userTurnLabel));
        session.addTurn(ConversationTurn.assistant(finalReply));

        return AssistantResponse.of(session.getSessionId(), finalReply, toolUsed, toolName);
    }

    private LlmResponse callLlmWithFallback(ConversationSession session, String userInput) {
        try {
            List<LlmMessage> history = session.getTurns().stream()
                    .map(t -> new LlmMessage(t.role(), t.content()))
                    .toList();
            return llmClient.complete(history, userInput);
        } catch (Exception ex) {
            log.error("LLM unavailable sessionId={} error={}", session.getSessionId(), ex.getMessage());
            return LlmResponse.text(FALLBACK_LLM);
        }
    }

    private LlmResponse callLlmAudioWithFallback(
            ConversationSession session, byte[] audioBytes, String mimeType) {
        try {
            return llmClient.completeAudio(audioBytes, mimeType);
        } catch (Exception ex) {
            log.error("LLM audio unavailable sessionId={} error={}", session.getSessionId(), ex.getMessage());
            return LlmResponse.text(FALLBACK_LLM);
        }
    }

    private String buildReplyWithToolData(String llmText, String toolName, Object toolData) {
        if (toolData == null) return llmText;
        Object payload = unwrapPayload(toolData);

        if ("search_public_events".equals(toolName) && isPagedOrList(payload)) {
            List<?> rawItems = extractRawList(payload);
            if (rawItems.isEmpty()) {
                return llmText + "\n\nAucun événement disponible pour le moment.";
            }
            StringBuilder sb = new StringBuilder(llmText).append("\n");
            for (Object item : rawItems) {
                if (item instanceof Map<?, ?> ev) {
                    sb.append("\n• ").append(str(ev.get("title"), "Événement"));
                    Object city = ev.get("city");
                    if (city != null && !String.valueOf(city).isBlank()) {
                        sb.append(" — ").append(city);
                    }
                    Object startsAt = ev.get("startsAt");
                    if (startsAt != null) {
                        sb.append(" | ").append(formatDate(String.valueOf(startsAt)));
                    }
                    Object price = ev.get("startingPrice");
                    if (price != null) {
                        sb.append(" | ").append(price).append(" MAD");
                    }
                    Object avail = ev.get("availability");
                    if (avail != null) {
                        sb.append(" (").append(translateAvailability(String.valueOf(avail))).append(")");
                    }
                } else if (item != null) {
                    sb.append("\n• ").append(item);
                }
            }
            return sb.toString();
        }

        if ("get_my_bookings".equals(toolName) && isPagedOrList(payload)) {
            List<?> rawItems = extractRawList(payload);
            if (rawItems.isEmpty()) {
                return llmText + "\n\nVous n'avez aucune réservation pour le moment.";
            }
            StringBuilder sb = new StringBuilder(llmText).append("\n");
            for (Object item : rawItems) {
                if (item instanceof Map<?, ?> b) {
                    sb.append("\n• ").append(str(b.get("eventTitle"), "Réservation"));
                    Object qty = b.get("quantity");
                    if (qty != null) {
                        sb.append(" — ").append(qty).append(" billet(s)");
                    }
                    Object total = b.get("totalPrice");
                    if (total != null) {
                        sb.append(" | ").append(total).append(" MAD");
                    }
                    Object status = b.get("status");
                    if (status != null) {
                        sb.append(" | ").append(status);
                    }
                } else if (item != null) {
                    sb.append("\n• ").append(item);
                }
            }
            return sb.toString();
        }

        if (payload instanceof Map<?, ?> map) {
            if ("get_public_event".equals(toolName)) {
                return String.format("%s%s — %s | %s MAD (%s)",
                        str(map.get("title"), "Événement"),
                        map.get("city") != null ? " (" + map.get("city") + ")" : "",
                        map.get("startsAt") != null ? formatDate(String.valueOf(map.get("startsAt"))) : "",
                        str(map.get("price"), "0"),
                        str(map.get("status"), ""));
            }
            if ("get_booking_status".equals(toolName)) {
                return String.format("Réservation %s : %s (%s billet(s), %s MAD)",
                        str(map.get("status"), ""),
                        str(map.get("eventTitle"), ""),
                        str(map.get("quantity"), "1"),
                        str(map.get("totalPrice"), "0"));
            }
        }

        return llmText + "\n\n" + payload;
    }

    private static Object unwrapPayload(Object toolData) {
        if (toolData instanceof Map<?, ?> m && m.containsKey("data")) {
            return m.get("data");
        }
        return toolData;
    }

    private static boolean isPagedOrList(Object payload) {
        return (payload instanceof Map<?, ?> m && m.get("content") instanceof List<?>)
                || payload instanceof List<?>;
    }

    private static List<?> extractRawList(Object payload) {
        if (payload instanceof Map<?, ?> m && m.get("content") instanceof List<?> list) {
            return list;
        }
        if (payload instanceof List<?> list) {
            return list;
        }
        return List.of();
    }

    private static String formatDate(String iso) {
        return iso.length() >= 16 ? iso.substring(0, 10) + " " + iso.substring(11, 16) : iso;
    }

    private static String translateAvailability(String avail) {
        return switch (avail) {
            case "AVAILABLE" -> "Disponible";
            case "LIMITED" -> "Places limitées";
            case "SOLD_OUT" -> "Complet";
            default -> avail;
        };
    }

    private static String str(Object v, String fallback) {
        return v == null ? fallback : String.valueOf(v);
    }
}
