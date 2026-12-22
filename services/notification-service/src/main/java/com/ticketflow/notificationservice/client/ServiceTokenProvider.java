package com.ticketflow.notificationservice.client;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.stereotype.Component;

@Component
public class ServiceTokenProvider {

    private static final String REGISTRATION_ID = "notification-service";

    private final ObjectProvider<OAuth2AuthorizedClientManager> clientManagerProvider;

    public ServiceTokenProvider(ObjectProvider<OAuth2AuthorizedClientManager> clientManagerProvider) {
        this.clientManagerProvider = clientManagerProvider;
    }

    public String bearerToken() {
        OAuth2AuthorizedClientManager manager = clientManagerProvider.getIfAvailable();
        if (manager == null) {
            return null;
        }
        OAuth2AuthorizeRequest request = OAuth2AuthorizeRequest
                .withClientRegistrationId(REGISTRATION_ID)
                .principal(REGISTRATION_ID)
                .build();
        OAuth2AuthorizedClient authorizedClient = manager.authorize(request);
        if (authorizedClient == null || authorizedClient.getAccessToken() == null) {
            return null;
        }
        return "Bearer " + authorizedClient.getAccessToken().getTokenValue();
    }
}
