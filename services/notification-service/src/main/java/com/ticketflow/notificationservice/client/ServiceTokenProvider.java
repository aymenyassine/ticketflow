package com.ticketflow.notificationservice.client;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.stereotype.Component;

@Component
public class ServiceTokenProvider {

    private static final String REGISTRATION_ID = "notification-service";

    private final OAuth2AuthorizedClientManager clientManager;

    @Autowired
    public ServiceTokenProvider(
            ObjectProvider<ClientRegistrationRepository> registrationsProvider,
            ObjectProvider<OAuth2AuthorizedClientService> authorizedClientServiceProvider) {
        ClientRegistrationRepository registrations = registrationsProvider.getIfAvailable();
        OAuth2AuthorizedClientService clientService = authorizedClientServiceProvider.getIfAvailable();
        if (registrations != null && clientService != null) {
            var manager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, clientService);
            manager.setAuthorizedClientProvider(
                    OAuth2AuthorizedClientProviderBuilder.builder().clientCredentials().build());
            this.clientManager = manager;
        } else {
            this.clientManager = null;
        }
    }

    public ServiceTokenProvider(ObjectProvider<OAuth2AuthorizedClientManager> clientManagerProvider) {
        this.clientManager = clientManagerProvider.getIfAvailable();
    }

    public String bearerToken() {
        if (clientManager == null) {
            return null;
        }
        OAuth2AuthorizeRequest request = OAuth2AuthorizeRequest
                .withClientRegistrationId(REGISTRATION_ID)
                .principal(REGISTRATION_ID)
                .build();
        OAuth2AuthorizedClient authorizedClient = clientManager.authorize(request);
        if (authorizedClient == null || authorizedClient.getAccessToken() == null) {
            return null;
        }
        return "Bearer " + authorizedClient.getAccessToken().getTokenValue();
    }
}
