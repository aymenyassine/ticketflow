package com.ticketflow.notificationservice.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.notificationservice.client.CustomerRecipientFeignClient;
import com.ticketflow.notificationservice.client.RecipientView;
import com.ticketflow.notificationservice.client.ServiceTokenProvider;
import com.ticketflow.notificationservice.entities.AttemptResult;
import com.ticketflow.notificationservice.entities.NotificationChannel;
import com.ticketflow.notificationservice.entities.NotificationPurpose;
import com.ticketflow.notificationservice.entities.NotificationRequest;
import com.ticketflow.notificationservice.entities.NotificationStatus;
import com.ticketflow.notificationservice.repos.DeliveryAttemptRepo;
import com.ticketflow.notificationservice.repos.NotificationRepo;
import feign.FeignException;
import feign.Request;
import feign.RequestTemplate;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@ActiveProfiles("test")
class NotificationServiceTest {

    private static final String SERVICE_AUTH = "Bearer service-token";

    @Autowired
    NotificationService notificationService;

    @Autowired
    NotificationRepo notificationRepo;

    @Autowired
    DeliveryAttemptRepo attemptRepo;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    MeterRegistry meterRegistry;

    @MockitoBean
    CustomerRecipientFeignClient customerClient;

    @MockitoBean
    ServiceTokenProvider tokenProvider;

    @MockitoBean
    KafkaTemplate<String, String> kafkaTemplate;

    @BeforeEach
    void setUp() {
        attemptRepo.deleteAll();
        notificationRepo.deleteAll();
        when(tokenProvider.bearerToken()).thenReturn(SERVICE_AUTH);
    }

    @Test
    void deduplicatesByEventIdAndChannel() {
        Long customerId = 42L;
        UUID bookingId = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();
        DomainEvent<JsonNode> event = domainEvent("BookingConfirmed", bookingId, correlationId, customerId);

        when(customerClient.notificationRecipient(
                eq(SERVICE_AUTH), eq(customerId), eq(NotificationPurpose.TRANSACTIONAL), any()))
                .thenReturn(new RecipientView("user@example.com", "@user", customerId));

        double beforeSent = meterRegistry.counter("notification.delivery.sent").count();

        notificationService.handleDomainEvent(event);
        notificationService.handleDomainEvent(event);

        List<NotificationRequest> requests = notificationRepo.findByEventId(event.eventId());
        assertThat(requests).hasSize(2);
        assertThat(requests).allSatisfy(req -> {
            assertThat(req.getStatus()).isEqualTo(NotificationStatus.SENT);
            assertThat(req.getCorrelationId()).isEqualTo(correlationId);
            assertThat(attemptRepo.countByNotificationRequestId(req.getId())).isEqualTo(1);
        });
        verify(customerClient, times(2))
                .notificationRecipient(eq(SERVICE_AUTH), eq(customerId), eq(NotificationPurpose.TRANSACTIONAL), any());
        assertThat(meterRegistry.counter("notification.delivery.sent").count()).isEqualTo(beforeSent + 2.0);
    }

    @Test
    void handlesOptOut403And404GracefullyWithoutRetrying() {
        Long customerId = 77L;
        UUID bookingId = UUID.randomUUID();
        DomainEvent<JsonNode> event403 = domainEvent("BookingConfirmed", bookingId, UUID.randomUUID(), customerId);
        DomainEvent<JsonNode> event404 = domainEvent("PaymentSucceeded", UUID.randomUUID(), UUID.randomUUID(), customerId);

        when(customerClient.notificationRecipient(
                SERVICE_AUTH, customerId, NotificationPurpose.TRANSACTIONAL, NotificationChannel.EMAIL))
                .thenThrow(feignError(403))
                .thenThrow(feignError(404));

        notificationService.handleDomainEvent(event403, List.of(NotificationChannel.EMAIL));
        notificationService.handleDomainEvent(event404, List.of(NotificationChannel.EMAIL));

        NotificationRequest req403 = notificationRepo
                .findByEventIdAndChannel(event403.eventId(), NotificationChannel.EMAIL).orElseThrow();
        assertThat(req403.getStatus()).isEqualTo(NotificationStatus.SKIPPED_OPT_OUT);
        assertThat(attemptRepo.findByNotificationRequestIdOrderByAttemptNoAsc(req403.getId()))
                .singleElement()
                .satisfies(attempt -> {
                    assertThat(attempt.getResult()).isEqualTo(AttemptResult.SKIPPED_OPT_OUT);
                    assertThat(attempt.getErrorCode()).isEqualTo("HTTP_403");
                });

        NotificationRequest req404 = notificationRepo
                .findByEventIdAndChannel(event404.eventId(), NotificationChannel.EMAIL).orElseThrow();
        assertThat(req404.getStatus()).isEqualTo(NotificationStatus.SKIPPED_OPT_OUT);
        assertThat(attemptRepo.findByNotificationRequestIdOrderByAttemptNoAsc(req404.getId()))
                .singleElement()
                .satisfies(attempt -> assertThat(attempt.getErrorCode()).isEqualTo("HTTP_404"));
    }

    @Test
    void marksMissingRecipientAsFailedWithoutRetrying() {
        Long customerId = 88L;
        DomainEvent<JsonNode> event = domainEvent("TicketIssued", UUID.randomUUID(), UUID.randomUUID(), customerId);

        when(customerClient.notificationRecipient(
                SERVICE_AUTH, customerId, NotificationPurpose.TRANSACTIONAL, NotificationChannel.EMAIL))
                .thenReturn(new RecipientView(null, null, customerId));

        double beforeFailures = meterRegistry.counter("notification.delivery.failures").count();

        notificationService.handleDomainEvent(event, List.of(NotificationChannel.EMAIL));

        NotificationRequest req = notificationRepo
                .findByEventIdAndChannel(event.eventId(), NotificationChannel.EMAIL).orElseThrow();
        assertThat(req.getStatus()).isEqualTo(NotificationStatus.FAILED);
        assertThat(attemptRepo.findByNotificationRequestIdOrderByAttemptNoAsc(req.getId()))
                .singleElement()
                .satisfies(attempt -> {
                    assertThat(attempt.getResult()).isEqualTo(AttemptResult.FAILED);
                    assertThat(attempt.getErrorCode()).isEqualTo("MISSING_RECIPIENT");
                });
        assertThat(meterRegistry.counter("notification.delivery.failures").count()).isEqualTo(beforeFailures + 1.0);
    }

    @Test
    void dispatchesMultiChannelAndPreservesCorrelationId() {
        Long customerId = 99L;
        UUID correlationId = UUID.randomUUID();
        DomainEvent<JsonNode> event = domainEvent("EventPublished", UUID.randomUUID(), correlationId, customerId);

        when(customerClient.notificationRecipient(
                eq(SERVICE_AUTH), eq(customerId), eq(NotificationPurpose.INFORMATIONAL), any()))
                .thenReturn(new RecipientView("user@example.com", "@tg_user", customerId));

        notificationService.handleDomainEvent(
                event,
                List.of(NotificationChannel.EMAIL, NotificationChannel.TELEGRAM, NotificationChannel.IN_APP));

        List<NotificationRequest> requests = notificationRepo.findByEventId(event.eventId());
        assertThat(requests).hasSize(3);
        assertThat(requests).extracting(NotificationRequest::getChannel)
                .containsExactlyInAnyOrder(NotificationChannel.EMAIL, NotificationChannel.TELEGRAM, NotificationChannel.IN_APP);
        assertThat(requests).allSatisfy(req -> {
            assertThat(req.getStatus()).isEqualTo(NotificationStatus.SENT);
            assertThat(req.getPurpose()).isEqualTo(NotificationPurpose.INFORMATIONAL);
            assertThat(req.getCorrelationId()).isEqualTo(correlationId);
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void serviceTokenProviderBuildsBearerTokenFromAuthorizedClientManager() {
        OAuth2AuthorizedClientManager manager = mock(OAuth2AuthorizedClientManager.class);
        ObjectProvider<OAuth2AuthorizedClientManager> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(manager);

        ClientRegistration registration = ClientRegistration.withRegistrationId("notification-service")
                .clientId("notification-service")
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .tokenUri("http://localhost:8180/realms/ticketflow/protocol/openid-connect/token")
                .build();
        OAuth2AccessToken token = new OAuth2AccessToken(
                OAuth2AccessToken.TokenType.BEARER,
                "issued-client-token",
                Instant.now(),
                Instant.now().plusSeconds(300));
        when(manager.authorize(any(OAuth2AuthorizeRequest.class)))
                .thenReturn(new OAuth2AuthorizedClient(registration, "notification-service", token));

        ServiceTokenProvider realProvider = new ServiceTokenProvider(provider);
        assertThat(realProvider.bearerToken()).isEqualTo("Bearer issued-client-token");
    }

    private DomainEvent<JsonNode> domainEvent(String type, UUID aggregateId, UUID correlationId, Long customerId) {
        JsonNode payload = jsonMapper.valueToTree(Map.of(
                "bookingId", aggregateId.toString(),
                "customerId", customerId));
        return DomainEvent.create(type, aggregateId, correlationId, payload);
    }

    private static FeignException feignError(int status) {
        Request request = Request.create(
                Request.HttpMethod.GET,
                "/internal/v1/customers/1/notification-recipient",
                Collections.emptyMap(),
                null,
                StandardCharsets.UTF_8,
                new RequestTemplate());
        return FeignException.errorStatus("notificationRecipient",
                feign.Response.builder()
                        .status(status)
                        .reason("Error")
                        .request(request)
                        .headers(Collections.emptyMap())
                        .build());
    }
}
