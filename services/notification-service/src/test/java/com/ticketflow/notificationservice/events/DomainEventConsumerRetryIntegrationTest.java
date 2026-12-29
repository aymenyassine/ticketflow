package com.ticketflow.notificationservice.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import com.ticketflow.kafka.consumer.DomainEventReader;
import com.ticketflow.kafka.exceptions.RetryableEventException;
import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.kafka.validation.DomainEventValidator;
import com.ticketflow.notificationservice.service.NotificationService;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.annotation.EnableKafkaRetryTopic;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(classes = DomainEventConsumerRetryIntegrationTest.Config.class, properties = {
        "spring.kafka.consumer.group-id=notification-service-retry-it",
        "spring.kafka.consumer.auto-offset-reset=earliest",
        "spring.kafka.producer.key-serializer=org.apache.kafka.common.serialization.StringSerializer",
        "spring.kafka.producer.value-serializer=org.apache.kafka.common.serialization.StringSerializer",
        "spring.kafka.consumer.key-deserializer=org.apache.kafka.common.serialization.StringDeserializer",
        "spring.kafka.consumer.value-deserializer=org.apache.kafka.common.serialization.StringDeserializer",
        "ticketflow.notification.retry.attempts=3"
})
@EmbeddedKafka(partitions = 3, topics = "booking.events.v1", bootstrapServersProperty = "spring.kafka.bootstrap-servers")
class DomainEventConsumerRetryIntegrationTest {

    @SpringBootConfiguration
    @ImportAutoConfiguration({KafkaAutoConfiguration.class, JacksonAutoConfiguration.class})
    @EnableKafkaRetryTopic
    @Import(DomainEventConsumer.class)
    static class Config {
        @Bean
        NotificationService notificationService() {
            return mock(NotificationService.class);
        }

        @Bean
        DomainEventValidator validator() {
            return new DomainEventValidator();
        }

        @Bean
        DomainEventReader reader(JsonMapper json, DomainEventValidator validator) {
            return new DomainEventReader(json, validator);
        }

        @Bean
        TaskScheduler taskScheduler() {
            var scheduler = new ThreadPoolTaskScheduler();
            scheduler.setPoolSize(2);
            scheduler.setThreadNamePrefix("notif-retry-it-");
            return scheduler;
        }
    }

    @Autowired
    KafkaTemplate<String, String> kafka;

    @Autowired
    EmbeddedKafkaBroker broker;

    @Autowired
    NotificationService notificationService;

    @Autowired
    JsonMapper json;

    @BeforeEach
    void setUp() {
        reset(notificationService);
    }

    @Test
    void transientAdapterFailureRetriesAndSucceeds() throws Exception {
        UUID bookingId = UUID.randomUUID();
        var event = DomainEvent.create(
                "BookingCancelled",
                bookingId,
                UUID.randomUUID(),
                Map.of("bookingId", bookingId.toString(), "customerId", 10L));

        doThrow(new RetryableEventException("transient", null))
                .doNothing()
                .when(notificationService).handleDomainEvent(any());

        kafka.send("booking.events.v1", bookingId.toString(), json.writeValueAsString(event))
                .get(10, TimeUnit.SECONDS);

        verify(notificationService, timeout(15000).times(2)).handleDomainEvent(any());
    }

    @Test
    void exhaustedRetriesRouteToDlqAndMarkDeadLettered() throws Exception {
        UUID bookingId = UUID.randomUUID();
        var event = DomainEvent.create(
                "BookingCancelled",
                bookingId,
                UUID.randomUUID(),
                Map.of("bookingId", bookingId.toString(), "customerId", 11L));

        doThrow(new RetryableEventException("persistent", null))
                .when(notificationService).handleDomainEvent(any());

        String dlt = "booking.events.v1.notification.dlq";
        try (var consumer = new KafkaConsumer<String, String>(
                KafkaTestUtils.consumerProps("dlq-observer-" + UUID.randomUUID(), "true", broker),
                new StringDeserializer(),
                new StringDeserializer())) {
            consumer.assign(List.of(new TopicPartition(dlt, 0), new TopicPartition(dlt, 1), new TopicPartition(dlt, 2)));
            consumer.seekToBeginning(consumer.assignment());

            kafka.send("booking.events.v1", bookingId.toString(), json.writeValueAsString(event))
                    .get(10, TimeUnit.SECONDS);

            verify(notificationService, timeout(20000).times(3)).handleDomainEvent(any());
            verify(notificationService, timeout(10000).times(1)).markDeadLettered(event.eventId());

            long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
            boolean found = false;
            while (System.nanoTime() < deadline && !found) {
                for (var record : consumer.poll(Duration.ofMillis(300))) {
                    if (bookingId.toString().equals(record.key())) {
                        assertNotNull(record.value());
                        found = true;
                        break;
                    }
                }
            }
            assertTrue(found, "Expected failed notification event in DLQ topic");
        }
    }

    @Test
    void invalidPayloadRoutesDirectlyToDlq() throws Exception {
        String key = UUID.randomUUID().toString();
        String body = "{broken";
        String dlt = "booking.events.v1.notification.dlq";

        try (var consumer = new KafkaConsumer<String, String>(
                KafkaTestUtils.consumerProps("dlq-invalid-" + UUID.randomUUID(), "true", broker),
                new StringDeserializer(),
                new StringDeserializer())) {
            consumer.assign(List.of(new TopicPartition(dlt, 0), new TopicPartition(dlt, 1), new TopicPartition(dlt, 2)));
            consumer.seekToBeginning(consumer.assignment());

            kafka.send("booking.events.v1", key, body).get(10, TimeUnit.SECONDS);

            long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
            boolean found = false;
            while (System.nanoTime() < deadline && !found) {
                for (var record : consumer.poll(Duration.ofMillis(300))) {
                    if (key.equals(record.key())) {
                        assertEquals(body, record.value());
                        found = true;
                        break;
                    }
                }
            }
            assertTrue(found, "Expected malformed event in DLQ topic");
        }
    }
}
