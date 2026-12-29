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

        // 1 — Récupérer ou créer la session TTL
        ConversationSession session = sessionStore.getOrCreate(request.sessionId(), ownerSubject);

        // 2 — Appeler le LLM avec l'historique (sans données sensibles)
        LlmResponse llmResponse = callLlmWithFallback(session, request.message());

        // 3 — Si le LLM suggère un outil, appliquer la politique et appeler MCP
        String finalReply;
        boolean toolUsed = false;
        String toolName  = null;

        if (llmResponse.toolSuggested()) {
            toolName = llmResponse.suggestedTool();
            McpTool.ToolResult toolResult = mcpClient.invoke(
                    new McpTool.ToolCall(toolName, Map.of(), bearerToken),
                    ownerSubject,
                    correlationId);

            if (toolResult.success()) {
                // Reformuler la réponse avec les données récupérées
                finalReply = buildReplyWithToolData(llmResponse.text(), toolResult.data());
                toolUsed = true;
            } else {
                // Outil refusé ou indisponible → réponse de repli
                finalReply = toolResult.errorMessage() != null
                        && toolResult.errorMessage().contains("not available")
                        ? FALLBACK_MCP
                        : toolResult.errorMessage();
                toolName = null;
            }
        } else {
            finalReply = llmResponse.text();
        }

        // 4 — Enregistrer le tour dans la session (contenu non sensible uniquement)
        session.addTurn(ConversationTurn.user(request.message()));
        session.addTurn(ConversationTurn.assistant(finalReply));

        return AssistantResponse.of(session.getSessionId(), finalReply, toolUsed, toolName);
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

    private String buildReplyWithToolData(String llmText, Object toolData) {
        if (toolData == null) return llmText;
        // Formater les données récupérées sous forme lisible
        return llmText + "\n\nDonnées récupérées : " + toolData;
    }
}
