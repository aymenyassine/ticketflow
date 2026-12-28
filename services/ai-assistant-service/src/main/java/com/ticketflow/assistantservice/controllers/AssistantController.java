package com.ticketflow.assistantservice.controllers;

import com.ticketflow.assistantservice.dto.AssistantRequest;
import com.ticketflow.assistantservice.dto.AssistantResponse;
import com.ticketflow.assistantservice.service.AssistantService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * TF-029 — Endpoints du dialogue assistant.
 *
 * <p>POST  /api/v1/assistant/chat           → envoyer un message
 * <p>DELETE /api/v1/assistant/sessions/{id} → purger le contexte
 */
@RestController
@RequestMapping("/api/v1/assistant")
public class AssistantController {

    private final AssistantService assistantService;

    public AssistantController(AssistantService assistantService) {
        this.assistantService = assistantService;
    }

    /**
     * Envoie un message à l'assistant et obtient une réponse.
     * Le LLM peut suggérer un outil ; c'est l'application qui décide de l'appeler.
     */
    @PostMapping("/chat")
    public AssistantResponse chat(
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(value = "X-Correlation-Id", required = false) String correlationIdHeader,
            @Valid @RequestBody AssistantRequest request) {

        String ownerSubject = jwt.getSubject();
        String bearerToken  = "Bearer " + jwt.getTokenValue();
        UUID correlationId  = parseCorrelationId(correlationIdHeader);

        return assistantService.chat(request, ownerSubject, bearerToken, correlationId);
    }

    /**
     * Purge le contexte de la session à la demande de l'utilisateur.
     * La session reste ouverte mais son historique est effacé.
     */
    @DeleteMapping("/sessions/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetSession(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String sessionId) {
        assistantService.resetSession(sessionId, jwt.getSubject());
    }

    private static UUID parseCorrelationId(String header) {
        if (header == null || header.isBlank()) return UUID.randomUUID();
        try {
            return UUID.fromString(header.trim());
        } catch (IllegalArgumentException ex) {
            return UUID.randomUUID();
        }
    }
}
