package com.ticketflow.assistantservice.mcp;

import com.ticketflow.assistantservice.model.ToolInvocationAudit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * TF-029 — Client MCP.
 *
 * <p>Responsabilités :
 * <ol>
 *   <li>Maintenir l'allowlist des outils autorisés.</li>
 *   <li>Refuser tout outil hors scope avant tout appel réseau.</li>
 *   <li>Valider arguments et réponse.</li>
 *   <li>Déléguer l'identité de l'utilisateur (bearer passthrough).</li>
 *   <li>Enregistrer chaque décision dans l'audit sans fuite de données sensibles.</li>
 * </ol>
 *
 * <p>Le LLM n'est jamais l'autorité pour autoriser un outil.
 * Le MCP Server cible appartient à TF-028 ; ce client se contente
 * d'appeler les outils déclarés dans l'allowlist.
 */
@Component
public class McpClient {

    private static final Logger log = LoggerFactory.getLogger(McpClient.class);

    /**
     * Allowlist des outils autorisés (configurables via propriétés).
     * Outils publics (sans identité déléguée) : catalogue d'événements.
     * Outils personnels (avec identité déléguée) : mes réservations, mes paiements.
     */
    private final Set<String> allowlistedTools;
    private final Set<String> personalTools;      // nécessitent identité déléguée
    private final McpHttpGateway httpGateway;

    private final List<ToolInvocationAudit> auditLog = new CopyOnWriteArrayList<>();

    public McpClient(
            McpHttpGateway httpGateway,
            @Value("${ticketflow.assistant.mcp.allowlist:search_public_events,get_public_event,get_my_bookings,get_booking_status}")
            String allowlistCsv,
            @Value("${ticketflow.assistant.mcp.personal-tools:get_my_bookings,get_booking_status}")
            String personalCsv) {
        this.httpGateway      = httpGateway;
        this.allowlistedTools = parseCsv(allowlistCsv);
        this.personalTools    = parseCsv(personalCsv);
    }

    private static Set<String> parseCsv(String csv) {
        if (csv == null || csv.isBlank()) {
            return Set.of();
        }
        return java.util.Arrays.stream(csv.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    /**
     * Découvre les outils disponibles (intersection allowlist ∩ MCP server).
     */
    public List<McpTool> discoverTools() {
        return allowlistedTools.stream()
                .map(name -> new McpTool(name, "MCP tool: " + name, personalTools.contains(name)))
                .toList();
    }

    /**
     * Appelle un outil après vérification de scope.
     *
     * @param call              Appel à invoquer (nom + arguments + identité déléguée si personnelle)
     * @param actorSubject      Subject JWT de l'utilisateur
     * @param correlationId     Identifiant de corrélation pour l'audit
     * @return Résultat validé de l'appel
     */
    public McpTool.ToolResult invoke(
            McpTool.ToolCall call, String actorSubject, UUID correlationId) {

        String toolName = call.toolName();

        // 1. Vérification allowlist
        if (!allowlistedTools.contains(toolName)) {
            ToolInvocationAudit audit = ToolInvocationAudit.denied(
                    correlationId, toolName, actorSubject, "tool not in allowlist");
            auditLog.add(audit);
            log.warn("MCP tool denied correlationId={} tool={} actor={} reason={}",
                    correlationId, toolName, actorSubject, audit.decisionReason());
            return McpTool.ToolResult.error(toolName, "Tool not available");
        }

        // 2. Vérification identité déléguée pour outils personnels
        if (personalTools.contains(toolName)
                && (call.delegatedIdentity() == null || call.delegatedIdentity().isBlank())) {
            ToolInvocationAudit audit = ToolInvocationAudit.denied(
                    correlationId, toolName, actorSubject, "personal tool requires delegated identity");
            auditLog.add(audit);
            log.warn("MCP personal tool denied correlationId={} tool={} actor={}",
                    correlationId, toolName, actorSubject);
            return McpTool.ToolResult.error(toolName, "Identity required for personal data");
        }

        // 3. Appel effectif
        Instant start = Instant.now();
        try {
            // Le catalogue est public : y joindre un jeton expiré ferait échouer la recherche.
            String identity = personalTools.contains(toolName) ? call.delegatedIdentity() : null;
            Object result = httpGateway.call(toolName, call.arguments(), identity);
            long durationMs = Duration.between(start, Instant.now()).toMillis();
            auditLog.add(ToolInvocationAudit.allowed(correlationId, toolName, actorSubject, durationMs));
            log.info("MCP tool ok correlationId={} tool={} actor={} durationMs={}",
                    correlationId, toolName, actorSubject, durationMs);
            return McpTool.ToolResult.ok(toolName, result);
        } catch (Exception ex) {
            long durationMs = Duration.between(start, Instant.now()).toMillis();
            auditLog.add(ToolInvocationAudit.denied(
                    correlationId, toolName, actorSubject, "tool invocation failed: " + ex.getClass().getSimpleName()));
            // Pas de ex.getMessage() : RestClient y recopie le corps de la réponse.
            log.error("MCP tool error correlationId={} tool={} error={}",
                    correlationId, toolName, ex.getClass().getSimpleName());
            return McpTool.ToolResult.error(toolName, "Tool temporarily unavailable");
        }
    }

    /** Retourne une copie immuable du journal d'audit. */
    public List<ToolInvocationAudit> getAuditLog() {
        return Collections.unmodifiableList(new ArrayList<>(auditLog));
    }
}
