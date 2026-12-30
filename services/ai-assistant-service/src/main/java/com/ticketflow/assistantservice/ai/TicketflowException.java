package com.ticketflow.assistantservice.ai;

/**
 * Échec d'un outil TicketFlow. Le message est transmis au modèle : il ne contient jamais
 * de corps de réponse HTTP, de jeton ni de détail technique.
 */
public class TicketflowException extends RuntimeException {

    public TicketflowException(String safeMessage) {
        super(safeMessage);
    }
}
