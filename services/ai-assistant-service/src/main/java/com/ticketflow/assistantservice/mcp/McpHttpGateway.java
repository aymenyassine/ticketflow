package com.ticketflow.assistantservice.mcp;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Map;

/**
 * TF-029 — Passerelle HTTP vers le MCP Server (TF-028).
 *
 * <p>Appelle le serveur MCP cible via HTTP POST /api/v1/mcp/tools/{toolName} en transmettant
 * l'identité déléguée dans le header Authorization quand présente.
 * Les outils publics n'ont pas d'identité déléguée.
 */
@Component
public class McpHttpGateway {

    private final RestClient restClient;

    @Autowired
    public McpHttpGateway(
            @Value("${ticketflow.assistant.mcp.base-url:http://localhost:8088}") String mcpBaseUrl,
            @Value("${ticketflow.assistant.mcp.connect-timeout-ms:2000}") long connectTimeoutMs,
            @Value("${ticketflow.assistant.mcp.read-timeout-ms:5000}") long readTimeoutMs) {
        this(RestClient.builder()
                .baseUrl(mcpBaseUrl)
                .requestFactory(requestFactory(connectTimeoutMs, readTimeoutMs)));
    }

    public McpHttpGateway(RestClient.Builder builder) {
        this.restClient = builder
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    private static SimpleClientHttpRequestFactory requestFactory(long connectTimeoutMs, long readTimeoutMs) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofMillis(connectTimeoutMs));
        requestFactory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        return requestFactory;
    }

    /**
     * Appelle l'outil {@code toolName} sur le MCP server.
     *
     * @param toolName          Nom de l'outil (ex: "search_public_events")
     * @param arguments         Arguments validés côté application
     * @param delegatedIdentity Bearer token de l'utilisateur si outil personnel, null sinon
     * @return Réponse brute du MCP server (Map ou List)
     */
    public Object call(String toolName, Map<String, Object> arguments, String delegatedIdentity) {
        RestClient.RequestBodySpec spec = restClient.post()
                .uri("/api/v1/mcp/tools/{toolName}", toolName)
                .contentType(MediaType.APPLICATION_JSON);

        if (delegatedIdentity != null && !delegatedIdentity.isBlank()) {
            spec.header(HttpHeaders.AUTHORIZATION, delegatedIdentity);
        }

        return spec.body(arguments != null ? arguments : Map.of())
                .retrieve()
                .body(Object.class);
    }
}
