package com.ticketflow.assistantservice.llm;

import java.util.List;
import java.util.Map;

/**
 * TF-029 — Interface du fournisseur LLM.
 *
 * <p>Interchangeable : on peut brancher OpenAI, Gemini ou un stub de test
 * sans changer AssistantService. Le LLM n'est jamais l'autorité pour
 * autoriser une action.
 */
public interface LlmClient {

    /**
     * Envoie l'historique de conversation et retourne la réponse du modèle.
     *
     * @param turns     Historique des tours (rôle + contenu non sensible)
     * @param userInput Dernière question de l'utilisateur
     * @return Réponse texte du modèle
     */
    LlmResponse complete(List<LlmMessage> turns, String userInput);

    /**
     * Comprend un message audio (note vocale) et retourne la réponse / suggestion d'outil.
     */
    default LlmResponse completeAudio(byte[] audioBytes, String mimeType) {
        return LlmResponse.text("La compréhension vocale nécessite un fournisseur LLM multimodal (Gemini).");
    }

    /**
     * Synthétise une réponse naturelle à partir du résultat brut d'un outil MCP.
     */
    default String summarizeToolResult(String userQuery, String toolName, Object toolData, String fallbackFormatted) {
        return fallbackFormatted;
    }

    record LlmMessage(String role, String content) {}

    record LlmResponse(String text, String suggestedTool, boolean toolSuggested, Map<String, Object> arguments) {
        /** Constructeur rétrocompatible sans arguments explicites. */
        public LlmResponse(String text, String suggestedTool, boolean toolSuggested) {
            this(text, suggestedTool, toolSuggested, Map.of());
        }

        /** Réponse sans suggestion d'outil. */
        public static LlmResponse text(String text) {
            return new LlmResponse(text, null, false, Map.of());
        }

        /** Réponse avec suggestion d'outil (à valider côté application). */
        public static LlmResponse withTool(String text, String toolName) {
            return new LlmResponse(text, toolName, true, Map.of());
        }

        /** Réponse avec suggestion d'outil et arguments extraits par le LLM. */
        public static LlmResponse withTool(String text, String toolName, Map<String, Object> arguments) {
            return new LlmResponse(text, toolName, true, arguments == null ? Map.of() : Map.copyOf(arguments));
        }
    }
}
