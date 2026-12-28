package com.ticketflow.assistantservice.llm;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * TF-029 — Implémentation stub du LLM (active par défaut si aucun provider configuré).
 *
 * <p>Détecte des mots-clés dans la question pour suggérer l'outil MCP approprié.
 * Ne prend jamais de décision d'autorisation.
 */
@Component
@ConditionalOnProperty(
        name  = "ticketflow.assistant.llm.provider",
        havingValue = "stub",
        matchIfMissing = true)
public class StubLlmClient implements LlmClient {

    @Override
    public LlmResponse complete(List<LlmMessage> turns, String userInput) {
        if (userInput == null || userInput.isBlank()) {
            return LlmResponse.text("Je n'ai pas compris votre question. Pouvez-vous reformuler ?");
        }
        String lower = userInput.toLowerCase(Locale.ROOT);

        // Suggestions d'outils basées sur des mots-clés — jamais une autorisation
        if (contains(lower, "événement", "event", "concert", "festival", "spectacle")) {
            if (contains(lower, "mes", "ma", "mon", "my")) {
                return LlmResponse.withTool(
                        "Je vais consulter vos réservations.", "get_my_bookings");
            }
            if (contains(lower, "détail", "detail")) {
                return LlmResponse.withTool(
                        "Je vais consulter les détails de l'événement.", "get_public_event");
            }
            return LlmResponse.withTool(
                    "Je vais chercher les événements disponibles.", "search_public_events");
        }
        if (contains(lower, "statut", "status", "état")) {
            return LlmResponse.withTool(
                    "Je vais vérifier le statut de votre réservation.", "get_booking_status");
        }
        if (contains(lower, "réservation", "booking", "billet", "ticket")) {
            return LlmResponse.withTool(
                    "Je vais consulter vos réservations.", "get_my_bookings");
        }

        return LlmResponse.text(
                "Je suis votre assistant TicketFlow. Je peux vous aider à trouver des événements " +
                "ou consulter vos réservations. Que souhaitez-vous savoir ?");
    }

    private static boolean contains(String text, String... keywords) {
        for (String kw : keywords) {
            if (text.contains(kw)) return true;
        }
        return false;
    }
}
