package com.ticketflow.paymentservice.events;

import com.ticketflow.kafka.consumer.DomainEventReader;
import com.ticketflow.kafka.exceptions.RetryableEventException;
import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.kafka.validation.DomainEventValidator;
import com.ticketflow.paymentservice.service.PaymentService;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.kafka.annotation.EnableKafkaRetryTopic;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(classes = BookingSagaRetryIntegrationTest.Config.class, properties = {
        "spring.kafka.consumer.group-id=payment-service-retry-it",
        "spring.kafka.consumer.auto-offset-reset=earliest",
        "spring.kafka.producer.key-serializer=org.apache.kafka.common.serialization.StringSerializer",
        "spring.kafka.producer.value-serializer=org.apache.kafka.common.serialization.StringSerializer",
        "spring.kafka.consumer.key-deserializer=org.apache.kafka.common.serialization.StringDeserializer",
        "spring.kafka.consumer.value-deserializer=org.apache.kafka.common.serialization.StringDeserializer"})
@EmbeddedKafka(partitions = 3, topics = "booking.events.v1", bootstrapServersProperty = "spring.kafka.bootstrap-servers")
class BookingSagaRetryIntegrationTest {
    @SpringBootConfiguration
    @ImportAutoConfiguration({KafkaAutoConfiguration.class, JacksonAutoConfiguration.class})
    @EnableKafkaRetryTopic
    @Import(BookingSagaCompensationConsumer.class)
    static class Config {
        @Bean PaymentService paymentService() { return mock(PaymentService.class); }
        @Bean DomainEventValidator validator() { return new DomainEventValidator(); }
        @Bean DomainEventReader reader(JsonMapper json, DomainEventValidator validator) {
            return spy(new DomainEventReader(json, validator));
        }
        @Bean TaskScheduler taskScheduler() {
            var scheduler = new ThreadPoolTaskScheduler();
            scheduler.setPoolSize(2);
            scheduler.setThreadNamePrefix("retry-it-");
            return scheduler;
        }
    }

    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired EmbeddedKafkaBroker broker;
    @Autowired PaymentService service;
    @Autowired DomainEventReader reader;
    @Autowired JsonMapper json;

    @Test void temporaryFailureRetriesExactlyThreeTimes() throws Exception {
        UUID booking = UUID.randomUUID();
        var event = DomainEvent.create("BookingCancelled", booking, UUID.randomUUID(), Map.of("bookingId", booking.toString()));
        when(service.handleBookingCompensationEvent(event.eventId(), "BookingCancelled", booking, event.correlationId()))
                .thenThrow(new RetryableEventException("temporary", null))
                .thenThrow(new RetryableEventException("temporary", null))
                .thenThrow(new RetryableEventException("temporary", null))
                .thenReturn(true);
        kafka.send("booking.events.v1", booking.toString(), json.writeValueAsString(event)).get(10, TimeUnit.SECONDS);
        verify(service, timeout(18000).times(4)).handleBookingCompensationEvent(
                event.eventId(), "BookingCancelled", booking, event.correlationId());
    }

    @Test void invalidJsonGoesDirectlyToDlqWithOriginalBodyAndKey() throws Exception {
        String key = UUID.randomUUID().toString();
        String body = "{broken";
        String dlt = "booking.events.v1.payment.dlq";
        try (var consumer = new KafkaConsumer<String, String>(
                KafkaTestUtils.consumerProps("dlq-observer-" + UUID.randomUUID(), "true", broker),
                new StringDeserializer(), new StringDeserializer())) {
            consumer.assign(List.of(new TopicPartition(dlt, 0), new TopicPartition(dlt, 1), new TopicPartition(dlt, 2)));
            consumer.seekToBeginning(consumer.assignment());
            kafka.send("booking.events.v1", key, body).get(10, TimeUnit.SECONDS);
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            boolean found = false;
            while (System.nanoTime() < deadline && !found) {
                for (var record : consumer.poll(Duration.ofMillis(500))) {
                    if (key.equals(record.key())) {
                        assertEquals(body, record.value());
                        assertNotNull(record.headers().lastHeader("kafka_original-topic"));
                        assertNotNull(record.headers().lastHeader("kafka_original-partition"));
                        assertNotNull(record.headers().lastHeader("kafka_original-offset"));
                        found = true;
                    }
                }
            }
            assertTrue(found, "invalid JSON was not transferred to DLT");
            verify(reader, times(1)).read(body);
        }
    }
}
