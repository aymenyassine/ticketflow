package com.ticketflow.notificationservice.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

import com.ticketflow.kafka.constants.KafkaTopics;
import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.notificationservice.NotificationServiceApplication;
import com.ticketflow.notificationservice.client.CustomerRecipientFeignClient;
import com.ticketflow.notificationservice.client.RecipientView;
import com.ticketflow.notificationservice.client.ServiceTokenProvider;
import com.ticketflow.notificationservice.entities.AttemptResult;
import com.ticketflow.notificationservice.entities.DeliveryAttempt;
import com.ticketflow.notificationservice.entities.NotificationRequest;
import com.ticketflow.notificationservice.entities.NotificationStatus;
import com.ticketflow.notificationservice.repos.DeliveryAttemptRepo;
import com.ticketflow.notificationservice.repos.NotificationRepo;
import feign.FeignException;
import feign.Request;
import feign.RequestTemplate;
import feign.Response;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * TF-022 — Integration tests (Testcontainers MySQL 8.4 + Apache Kafka) covering
 * BookingConfirmed + TicketIssued notification flow, correlationId propagation,
 * idempotent redelivery deduplication, transient Feign retry recovery, and DLQ routing.
 */
@SpringBootTest(classes = NotificationServiceApplication.class, properties = {
        "spring.cloud.config.enabled=false",
        "spring.cloud.discovery.enabled=false",
        "eureka.client.enabled=false",
        "spring.kafka.consumer.group-id=notification-service-tf022-it",
        "spring.kafka.consumer.auto-offset-reset=earliest",
        "spring.kafka.producer.key-serializer=org.apache.kafka.common.serialization.StringSerializer",
        "spring.kafka.producer.value-serializer=org.apache.kafka.common.serialization.StringSerializer",
        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost:9999/unused",
        "spring.autoconfigure.exclude=org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientAutoConfiguration",
        "ticketflow.notification.retry.attempts=3"
})
@DirtiesContext
@Testcontainers
class TicketNotificationFlowIT {

    @Container
    @ServiceConnection
    @SuppressWarnings("resource")
    static final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("notification_tf022_it")
            .withUsername("ticketflow")
            .withPassword("ticketflow");

    @Container
    @ServiceConnection
    @SuppressWarnings("resource")
    static final KafkaContainer kafkaContainer = new KafkaContainer("apache/kafka-native:3.8.0");

    @Autowired
    KafkaTemplate<String, String> kafka;

    @Autowired
    JsonMapper json;

    @Autowired
    NotificationRepo notificationRepo;

    @Autowired
    DeliveryAttemptRepo attemptRepo;

    @MockitoBean
    CustomerRecipientFeignClient customerClient;

    @MockitoBean
    ServiceTokenProvider tokenProvider;

    @BeforeEach
    void setUp() {
        attemptRepo.deleteAll();
        notificationRepo.deleteAll();
        when(tokenProvider.bearerToken()).thenReturn("Bearer svc-it-token");
        when(customerClient.notificationRecipient(any(), anyLong(), any(), any()))
                .thenReturn(new RecipientView("demo-client@ticketflow.test", null, 42L));
    }

    @Test
    void bookingConfirmedAndTicketIssuedPreserveCorrelationIdAndDeduplicateRedelivery() throws Exception {
        UUID correlationId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID ticketId = UUID.randomUUID();

        var bookingConfirmed = DomainEvent.create(
                "BookingConfirmed",
                bookingId,
                correlationId,
                Map.of(
                        "bookingId", bookingId.toString(),
                        "customerId", 42L,
                        "eventId", eventId.toString(),
                        "quantity", 1));

        var ticketIssued = DomainEvent.create(
                "TicketIssued",
                ticketId,
                correlationId,
                Map.of(
                        "ticketId", ticketId.toString(),
                        "bookingId", bookingId.toString(),
                        "customerId", 42L,
                        "eventId", eventId.toString()));

        String bookingPayload = json.writeValueAsString(bookingConfirmed);
        String ticketPayload = json.writeValueAsString(ticketIssued);

        kafka.send(KafkaTopics.BOOKING, bookingId.toString(), bookingPayload).get(10, TimeUnit.SECONDS);
        kafka.send(KafkaTopics.TICKET, ticketId.toString(), ticketPayload).get(10, TimeUnit.SECONDS);

        List<NotificationRequest> bookingRequests = awaitSentForEvent(bookingConfirmed.eventId(), 2);
        List<NotificationRequest> ticketRequests = awaitSentForEvent(ticketIssued.eventId(), 2);

        assertThat(bookingRequests).allSatisfy(req -> {
            assertThat(req.getCorrelationId()).isEqualTo(correlationId);
            assertThat(req.getStatus()).isEqualTo(NotificationStatus.SENT);
            List<DeliveryAttempt> attempts = attemptRepo.findByNotificationRequestIdOrderByAttemptNoAsc(req.getId());
            assertThat(attempts).hasSize(1);
            assertThat(attempts.getFirst().getResult()).isEqualTo(AttemptResult.SENT);
            assertThat(attempts.getFirst().getAttemptNo()).isEqualTo(1);
        });

        assertThat(ticketRequests).allSatisfy(req -> {
            assertThat(req.getCorrelationId()).isEqualTo(correlationId);
            assertThat(req.getStatus()).isEqualTo(NotificationStatus.SENT);
            List<DeliveryAttempt> attempts = attemptRepo.findByNotificationRequestIdOrderByAttemptNoAsc(req.getId());
            assertThat(attempts).hasSize(1);
            assertThat(attempts.getFirst().getResult()).isEqualTo(AttemptResult.SENT);
            assertThat(attempts.getFirst().getAttemptNo()).isEqualTo(1);
        });

        // Redeliver the exact same events (same eventId) -> zero duplicate NotificationRequest or DeliveryAttempt rows
        kafka.send(KafkaTopics.BOOKING, bookingId.toString(), bookingPayload).get(10, TimeUnit.SECONDS);
        kafka.send(KafkaTopics.TICKET, ticketId.toString(), ticketPayload).get(10, TimeUnit.SECONDS);
        Thread.sleep(1500);

        assertThat(notificationRepo.findByEventId(bookingConfirmed.eventId())).hasSize(2);
        assertThat(notificationRepo.findByEventId(ticketIssued.eventId())).hasSize(2);
        assertThat(attemptRepo.findAll()).hasSize(4);
    }

    @Test
    void transientCustomerClientFailureRetriesAndRecovers() throws Exception {
        AtomicInteger calls = new AtomicInteger(0);
        when(customerClient.notificationRecipient(any(), anyLong(), any(), any())).thenAnswer(inv -> {
            if (calls.incrementAndGet() <= 2) {
                throw feignError(503);
            }
            return new RecipientView("retry-ok@ticketflow.test", null, 42L);
        });

        UUID correlationId = UUID.randomUUID();
        UUID ticketId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        var ticketIssued = DomainEvent.create(
                "TicketIssued",
                ticketId,
                correlationId,
                Map.of(
                        "ticketId", ticketId.toString(),
                        "bookingId", bookingId.toString(),
                        "customerId", 42L,
                        "eventId", UUID.randomUUID().toString()));

        kafka.send(KafkaTopics.TICKET, ticketId.toString(), json.writeValueAsString(ticketIssued))
                .get(10, TimeUnit.SECONDS);

        List<NotificationRequest> requests = awaitSentForEvent(ticketIssued.eventId(), 2);
        assertThat(requests).allSatisfy(req -> {
            assertThat(req.getCorrelationId()).isEqualTo(correlationId);
            assertThat(req.getStatus()).isEqualTo(NotificationStatus.SENT);
            List<DeliveryAttempt> attempts = attemptRepo.findByNotificationRequestIdOrderByAttemptNoAsc(req.getId());
            assertThat(attempts).hasSize(2);
            assertThat(attempts.get(0).getAttemptNo()).isEqualTo(1);
            assertThat(attempts.get(0).getResult()).isEqualTo(AttemptResult.FAILED);
            assertThat(attempts.get(0).getErrorCode()).isEqualTo("FEIGN_503");
            assertThat(attempts.get(1).getAttemptNo()).isEqualTo(2);
            assertThat(attempts.get(1).getResult()).isEqualTo(AttemptResult.SENT);
        });
    }

    @Test
    void invalidEventRoutesToDlqWithoutBlockingSubsequentValidEvent() throws Exception {
        String dlqTopic = KafkaTopics.TICKET + ".notification.dlq";
        String malformedKey = "bad-" + UUID.randomUUID();
        String malformedPayload = "{invalid-json";

        try (var dlqConsumer = new KafkaConsumer<String, String>(
                Map.of(
                        "bootstrap.servers", kafkaContainer.getBootstrapServers(),
                        "group.id", "tf022-dlq-observer-" + UUID.randomUUID(),
                        "auto.offset.reset", "earliest"),
                new StringDeserializer(),
                new StringDeserializer())) {
            dlqConsumer.subscribe(List.of(dlqTopic));

            kafka.send(KafkaTopics.TICKET, malformedKey, malformedPayload).get(10, TimeUnit.SECONDS);

            UUID correlationId = UUID.randomUUID();
            UUID ticketId = UUID.randomUUID();
            var validEvent = DomainEvent.create(
                    "TicketIssued",
                    ticketId,
                    correlationId,
                    Map.of(
                            "ticketId", ticketId.toString(),
                            "bookingId", UUID.randomUUID().toString(),
                            "customerId", 42L,
                            "eventId", UUID.randomUUID().toString()));

            kafka.send(KafkaTopics.TICKET, ticketId.toString(), json.writeValueAsString(validEvent))
                    .get(10, TimeUnit.SECONDS);

            List<NotificationRequest> validRequests = awaitSentForEvent(validEvent.eventId(), 2);
            assertThat(validRequests).allSatisfy(req ->
                    assertThat(req.getCorrelationId()).isEqualTo(correlationId));

            boolean dlqReceived = false;
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            while (System.nanoTime() < deadline && !dlqReceived) {
                for (var record : dlqConsumer.poll(Duration.ofMillis(300))) {
                    if (malformedKey.equals(record.key()) && malformedPayload.equals(record.value())) {
                        dlqReceived = true;
                        break;
                    }
                }
            }
            assertThat(dlqReceived).isTrue();
        }
    }

    private List<NotificationRequest> awaitSentForEvent(UUID eventId, int expectedCount) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            List<NotificationRequest> rows = notificationRepo.findByEventId(eventId);
            if (rows.size() >= expectedCount
                    && rows.stream().allMatch(r -> r.getStatus() == NotificationStatus.SENT)) {
                return rows;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("Timed out waiting for " + expectedCount + " SENT notifications for eventId=" + eventId);
    }

    private static FeignException feignError(int status) {
        Request request = Request.create(
                Request.HttpMethod.GET,
                "/internal/v1/customers/42/notification-recipient",
                Collections.emptyMap(),
                null,
                StandardCharsets.UTF_8,
                new RequestTemplate());
        return FeignException.errorStatus(
                "notificationRecipient",
                Response.builder()
                        .status(status)
                        .reason("Service Unavailable")
                        .request(request)
                        .headers(Collections.emptyMap())
                        .build());
    }
}
