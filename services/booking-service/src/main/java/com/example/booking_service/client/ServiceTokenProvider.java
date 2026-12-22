package com.example.booking_service.client;

import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;

/** Obtains the booking-service client-credentials token used by Event inventory. */
@Component
public class ServiceTokenProvider {
    private final RestClient restClient;
    private final String tokenUri;
    private final String clientId;
    private final String clientSecret;

    public ServiceTokenProvider(
            @Value("${ticketflow.booking.token-uri:http://localhost:8180/realms/ticketflow/protocol/openid-connect/token}") String tokenUri,
            @Value("${ticketflow.booking.client-id:booking-service}") String clientId,
            @Value("${ticketflow.booking.client-secret:}") String clientSecret) {
        this.restClient = RestClient.create();
        this.tokenUri = tokenUri;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
    }

    public String authorizationHeader() {
        if (clientSecret == null || clientSecret.isBlank()) {
            throw new IllegalStateException("booking-service client secret is not configured");
        }
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        Map<?, ?> response = restClient.post().uri(tokenUri)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form).retrieve().body(Map.class);
        Object token = response == null ? null : response.get("access_token");
        if (token == null || token.toString().isBlank()) {
            throw new IllegalStateException("Keycloak did not return a booking-service access token");
        }
        return "Bearer " + token;
    }
}
