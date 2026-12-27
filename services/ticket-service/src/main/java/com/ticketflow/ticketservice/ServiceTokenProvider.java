package com.ticketflow.ticketservice;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Obtains and caches the ticket-service client-credentials token used by Booking confirmation. */
@Component
public class ServiceTokenProvider {
    private static final Logger log = LoggerFactory.getLogger(ServiceTokenProvider.class);
    private static final long REFRESH_SKEW_SECONDS = 30;
    private static final long DEFAULT_EXPIRES_IN_SECONDS = 60;

    private final RestClient restClient;
    private final String tokenUri;
    private final String clientId;
    private final String clientSecret;
    private volatile CachedToken cachedToken;

    public ServiceTokenProvider(
            @Value("${ticketflow.ticket.token-uri:http://localhost:8180/realms/ticketflow/protocol/openid-connect/token}") String tokenUri,
            @Value("${ticketflow.ticket.client-id:ticket-service}") String clientId,
            @Value("${ticketflow.ticket.client-secret:}") String clientSecret) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(2));
        requestFactory.setReadTimeout(Duration.ofSeconds(3));
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();
        this.tokenUri = tokenUri;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
    }

    public String authorizationHeader() {
        CachedToken current = cachedToken;
        Instant now = Instant.now();
        if (current != null && now.isBefore(current.refreshAt())) {
            return current.header();
        }
        synchronized (this) {
            current = cachedToken;
            now = Instant.now();
            if (current != null && now.isBefore(current.refreshAt())) {
                return current.header();
            }
            if (clientSecret == null || clientSecret.isBlank()) {
                log.error("Service token unavailable reason=client-secret-not-configured");
                throw new IllegalStateException("Service token unavailable");
            }
            var form = new LinkedMultiValueMap<String, String>();
            form.add("grant_type", "client_credentials");
            form.add("scope", "booking:internal");
            form.add("client_id", clientId);
            form.add("client_secret", clientSecret);
            Map<?, ?> response;
            try {
                response = restClient.post().uri(tokenUri)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .body(form).retrieve().body(Map.class);
            } catch (RestClientException ex) {
                // The exception message can contain the provider URL and response body.
                log.warn("Service token unavailable reason={}", ex.getClass().getSimpleName());
                throw new IllegalStateException("Service token unavailable");
            }
            Object token = response == null ? null : response.get("access_token");
            if (token == null || token.toString().isBlank()) {
                log.warn("Service token unavailable reason=empty-response");
                throw new IllegalStateException("Service token unavailable");
            }
            long expiresIn = parseExpiresIn(response.get("expires_in"));
            long refreshDelay = Math.max(1, expiresIn - REFRESH_SKEW_SECONDS);
            String header = "Bearer " + token;
            cachedToken = new CachedToken(header, now.plusSeconds(refreshDelay));
            return header;
        }
    }

    /** Forgets a token refused by its recipient, unless another request already replaced it. */
    public synchronized void invalidate(String authorizationHeader) {
        if (cachedToken != null && cachedToken.header().equals(authorizationHeader)) cachedToken = null;
    }

    private static long parseExpiresIn(Object raw) {
        if (raw instanceof Number number) {
            return Math.max(1, number.longValue());
        }
        if (raw != null) {
            try {
                return Math.max(1, Long.parseLong(raw.toString()));
            } catch (NumberFormatException ignored) {
                return DEFAULT_EXPIRES_IN_SECONDS;
            }
        }
        return DEFAULT_EXPIRES_IN_SECONDS;
    }

    private record CachedToken(String header, Instant refreshAt) {
        @Override public String toString() { return "CachedToken[redacted]"; }
    }
}

