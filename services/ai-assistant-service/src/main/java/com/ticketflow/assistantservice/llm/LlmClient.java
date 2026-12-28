package com.ticketflow.assistantservice.llm;

import java.util.List;

/**
 * TF-029 — Interface du fournisseur LLM.
 *
 * <p>Interchangeable : on peut brancher OpenAI, Ollama ou un stub de test
 * sans changer AssistantService. Le LLM n'est jamais l'autorité pour
 * autoriser une action.
 */
public interface LlmClient {

    /**
     * Envoie l'historique de conversation et retourne la réponse du modèle.
     *
     * @param turns    Historique des tours (rôle + contenu non sensible)
     * @param userInput Dernière question de l'utilisateur
     * @return Réponse texte du modèle
     */
    LlmResponse complete(List<LlmMessage> turns, String userInput);

    record LlmMessage(String role, String content) {}

    record LlmResponse(String text, String suggestedTool, boolean toolSuggested) {
        /** Réponse sans suggestion d'outil. */
        public static LlmResponse text(String text) {
            return new LlmResponse(text, null, false);
        }
        /** Réponse avec suggestion d'outil (à valider côté application). */
        public static LlmResponse withTool(String text, String toolName) {
            return new LlmResponse(text, toolName, true);
        }
    }
}
