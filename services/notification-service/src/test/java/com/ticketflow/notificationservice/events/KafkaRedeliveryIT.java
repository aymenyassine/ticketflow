package com.ticketflow.notificationservice.events;

import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.notificationservice.NotificationServiceApplication;
import com.ticketflow.notificationservice.client.CustomerRecipientFeignClient;
import com.ticketflow.notificationservice.client.RecipientView;
import com.ticketflow.notificationservice.client.ServiceTokenProvider;
import com.ticketflow.notificationservice.entities.NotificationStatus;
import com.ticketflow.notificationservice.repos.DeliveryAttemptRepo;
import com.ticketflow.notificationservice.repos.NotificationRepo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

/**
 * TF-016 — Test d'intégration Testcontainers (MySQL 8.4 + Apache Kafka).
 *
 * <p>Vérifie la consommation réelle depuis Kafka, la persistance transactionnelle
 * MySQL (Flyway), la déduplication idempotente lors d'une redelivery (event livré
 * deux fois) et l'absence de perte de message.
 */
@SpringBootTest(classes = NotificationServiceApplication.class, properties = {
        "spring.cloud.config.enabled=false",
        "spring.cloud.discovery.enabled=false",
        "eureka.client.enabled=false",
        "spring.kafka.consumer.auto-offset-reset=earliest",
        "spring.kafka.producer.key-serializer=org.apache.kafka.common.serialization.StringSerializer",
        "spring.kafka.producer.value-serializer=org.apache.kafka.common.serialization.StringSerializer",
        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost:9999/unused",
        "spring.autoconfigure.exclude=org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientAutoConfiguration"
})
@Testcontainers
class KafkaRedeliveryIT {

    @Container
    @ServiceConnection
    @SuppressWarnings("resource")
    static final MySQLContainer<?> mysql =
            new MySQLContainer<>("mysql:8.4")
                    .withDatabaseName("notification_it")
                    .withUsername("ticketflow")
                    .withPassword("ticketflow");

    @Container
    @ServiceConnection
    @SuppressWarnings("resource")
    static final KafkaContainer kafkaContainer =
            new KafkaContainer("apache/kafka-native:3.8.0");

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
                .thenReturn(new RecipientView("it-user@ticketflow.test", null, 42L));
    }

    @Test
    void redeliveryOfSameEventIdIsDeduplicatedAndSubsequentEventIsNotLost() throws Exception {
        UUID bookingId = UUID.randomUUID();
        var firstEvent = DomainEvent.create(
                "BookingConfirmed",
                bookingId,
                UUID.randomUUID(),
                Map.of(
                        "bookingId", bookingId.toString(),
                        "customerId", 42L,
                        "eventId", UUID.randomUUID().toString(),
                        "quantity", 2));
        String payload = json.writeValueAsString(firstEvent);

        // 1. Premier envoi
        kafka.send("booking.events.v1", bookingId.toString(), payload).get(10, TimeUnit.SECONDS);

        awaitNotificationsForEvent(firstEvent.eventId(), 2);
        long countAfterFirst = notificationRepo.findAll().stream()
                .filter(n -> firstEvent.eventId().equals(n.getEventId()))
                .count();
        assertThat(countAfterFirst).isEqualTo(2);
        assertThat(notificationRepo.findAll())
                .allSatisfy(n -> assertThat(n.getStatus()).isEqualTo(NotificationStatus.SENT));

        // 2. Redelivery du même eventId → aucun doublon créé
        kafka.send("booking.events.v1", bookingId.toString(), payload).get(10, TimeUnit.SECONDS);
        Thread.sleep(1500);

        long countAfterRedelivery = notificationRepo.findAll().stream()
                .filter(n -> firstEvent.eventId().equals(n.getEventId()))
                .count();
        assertThat(countAfterRedelivery).isEqualTo(countAfterFirst);

        // 3. Deuxième événement distinct → bien consommé et persisté (aucun message perdu)
        UUID secondBookingId = UUID.randomUUID();
        var secondEvent = DomainEvent.create(
                "BookingConfirmed",
                secondBookingId,
                UUID.randomUUID(),
                Map.of(
                        "bookingId", secondBookingId.toString(),
                        "customerId", 42L,
                        "eventId", UUID.randomUUID().toString(),
                        "quantity", 1));
        kafka.send("booking.events.v1", secondBookingId.toString(), json.writeValueAsString(secondEvent))
                .get(10, TimeUnit.SECONDS);

        awaitNotificationsForEvent(secondEvent.eventId(), 2);
        long secondCount = notificationRepo.findAll().stream()
                .filter(n -> secondEvent.eventId().equals(n.getEventId()))
                .count();
        assertThat(secondCount).isGreaterThanOrEqualTo(1);
    }

    private void awaitNotificationsForEvent(UUID eventId, int minCount) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (System.nanoTime() < deadline) {
            long count = notificationRepo.findAll().stream()
                    .filter(n -> eventId.equals(n.getEventId()))
                    .count();
            if (count >= minCount) {
                return;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("Timed out waiting for notifications for eventId=" + eventId);
    }
}
