package com.ticketflow.kafka;

import com.ticketflow.kafka.constants.KafkaTopics;
import com.ticketflow.kafka.consumer.DomainEventReader;
import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.kafka.producer.DomainEventPublisher;
import com.ticketflow.kafka.validation.DomainEventValidator;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DomainEventCorrelationAndMetricsTest {

    @AfterEach
    void cleanupMdc() {
        MDC.remove("correlationId");
    }

    @Test
    @SuppressWarnings("unchecked")
    void publisherPropagatesCorrelationInEnvelopeBindsMdcAndRecordsMetric() {
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        when(kafka.send(org.mockito.ArgumentMatchers.any(org.apache.kafka.clients.producer.ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(null));
        JsonMapper json = JsonMapper.builder().build();
        DomainEventValidator validator = new DomainEventValidator();
        SimpleMeterRegistry registry = new SimpleMeterRegistry();

        DomainEventPublisher publisher = new DomainEventPublisher(kafka, json, validator, registry);
        UUID correlationId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        DomainEvent<Map<String, Object>> event = DomainEvent.create(
                "BookingCancelled",
                bookingId,
                correlationId,
                Map.of("bookingId", bookingId.toString(), "reason", "user_cancelled"));

        publisher.publish(KafkaTopics.BOOKING, event);

        ArgumentCaptor<org.apache.kafka.clients.producer.ProducerRecord<String, String>> recordCaptor =
                ArgumentCaptor.forClass(org.apache.kafka.clients.producer.ProducerRecord.class);
        verify(kafka).send(recordCaptor.capture());

        var sent = recordCaptor.getValue();
        assertThat(sent.topic()).isEqualTo(KafkaTopics.BOOKING);
        assertThat(sent.key()).isEqualTo(bookingId.toString());
        assertThat(sent.value()).contains("\"correlationId\":\"" + correlationId + "\"");
        var corrHeader = sent.headers().lastHeader("X-Correlation-ID");
        assertThat(corrHeader).isNotNull();
        assertThat(new String(corrHeader.value(), java.nio.charset.StandardCharsets.UTF_8))
                .isEqualTo(correlationId.toString());
        assertThat(MDC.get("correlationId")).isNull();
        assertThat(registry.get("ticketflow.kafka.publish")
                .tag("topic", KafkaTopics.BOOKING)
                .tag("eventType", "BookingCancelled")
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    void readerCorrelationScopeBindsAndRestoresMdc() throws Exception {
        UUID correlationId = UUID.randomUUID();
        DomainEvent<Map<String, Object>> event = DomainEvent.create(
                "BookingConfirmed",
                UUID.randomUUID(),
                correlationId,
                Map.of("bookingId", UUID.randomUUID().toString()));

        try (var ignored = DomainEventReader.correlationScope(event)) {
            assertThat(MDC.get("correlationId")).isEqualTo(correlationId.toString());
        }
        assertThat(MDC.get("correlationId")).isNull();
    }
}
