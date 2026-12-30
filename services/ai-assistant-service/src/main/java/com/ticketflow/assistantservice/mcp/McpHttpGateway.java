package com.ticketflow.assistantservice.mcp;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Map;

/**
 * TF-029 — Passerelle HTTP vers le MCP Server (TF-028).
 *
 * <p>Appelle le serveur MCP cible via HTTP en transmettant l'identité
 * déléguée dans le header Authorization quand présente.
 * Les outils publics n'ont pas d'identité déléguée.
 */
@Component
public class McpHttpGateway {

    private final RestClient restClient;
    private final String mcpBaseUrl;

    public McpHttpGateway(
            @Value("${ticketflow.assistant.mcp.base-url:http://localhost:8085}") String mcpBaseUrl) {
        this.mcpBaseUrl = mcpBaseUrl;
        this.restClient = RestClient.builder()
                .baseUrl(mcpBaseUrl)
                .requestInterceptor((request, body, execution) -> {
                    request.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                    return execution.execute(request, body);
                })
                .build();
    }

    /**
     * Appelle l'outil {@code toolName} sur le MCP server.
     *
     * @param toolName          Nom de l'outil (ex: "get_events")
     * @param arguments         Arguments validés côté application
     * @param delegatedIdentity Bearer token de l'utilisateur si outil personnel, null sinon
     * @return Réponse brute du MCP server (Map ou List)
     */
    public Object call(String toolName, Map<String, Object> arguments, String delegatedIdentity) {
        var spec = restClient.post()
                .uri("/mcp/tools/{tool}", toolName)
                .body(arguments != null ? arguments : Map.of());

        if (delegatedIdentity != null && !delegatedIdentity.isBlank()) {
            spec = restClient.post()
                    .uri("/mcp/tools/{tool}", toolName)
                    .header("Authorization", delegatedIdentity)
                    .body(arguments != null ? arguments : Map.of());
        }

        return spec.retrieve().body(Object.class);
    }
}
