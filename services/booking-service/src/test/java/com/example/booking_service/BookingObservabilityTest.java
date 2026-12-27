package com.example.booking_service;

import com.example.booking_service.entities.OutboxEvent;
import com.example.booking_service.events.OutboxPublisher;
import com.example.booking_service.repos.OutboxEventRepo;
import com.ticketflow.kafka.constants.KafkaTopics;
import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.kafka.producer.DomainEventPublisher;
import com.ticketflow.security.observability.Resilience4jTelemetryConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BookingObservabilityTest {

    @Test
    @SuppressWarnings("unchecked")
    void outboxPublisherRecordsRetryAndDlqMetrics() {
        OutboxEventRepo repo = mock(OutboxEventRepo.class);
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        JsonMapper json = JsonMapper.builder().build();
        DomainEventPublisher publisher = new DomainEventPublisher(
                kafka, json, new com.ticketflow.kafka.validation.DomainEventValidator());
        SimpleMeterRegistry meters = new SimpleMeterRegistry();

        UUID bookingId = UUID.randomUUID();
        OutboxEvent event = new OutboxEvent(
                UUID.randomUUID(),
                "BookingConfirmed",
                1,
                Instant.now(),
                bookingId,
                UUID.randomUUID(),
                "{\"bookingId\":\"" + bookingId + "\",\"customerId\":42,\"eventId\":\"" + UUID.randomUUID() + "\",\"quantity\":2}");

        when(repo.findTop50BySentAtIsNullAndDeadLetteredAtIsNullOrderByOccurredAtUtcAscEventIdAsc())
                .thenReturn(List.of(event));
        when(kafka.send(org.mockito.ArgumentMatchers.any(org.apache.kafka.clients.producer.ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));
        when(kafka.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));

        OutboxPublisher outboxPublisher = new OutboxPublisher(
                repo,
                publisher,
                kafka,
                JsonMapper.builder().build(),
                KafkaTopics.BOOKING,
                "booking.events.v1.dlq",
                2,
                meters);

        // Attempt 1 -> retry metric
        outboxPublisher.publishPending();
        assertThat(meters.get("ticketflow.kafka.outbox.retry")
                .tag("service", "booking-service")
                .counter().count()).isEqualTo(1.0);

        // Attempt 2 -> max attempts reached -> DLQ metric
        outboxPublisher.publishPending();
        assertThat(meters.get("ticketflow.kafka.dlq")
                .tag("service", "booking-service")
                .tag("topic", "booking.events.v1.dlq")
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    @SuppressWarnings("unchecked")
    void resilience4jTelemetryRecordsCircuitTransitionsAndFallbackWithoutMaskingFailure() {
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .slidingWindowSize(2)
                .minimumNumberOfCalls(2)
                .failureRateThreshold(50)
                .build();
        CircuitBreakerRegistry registry = CircuitBreakerRegistry.of(config);

        ObjectProvider<CircuitBreakerRegistry> regProvider = mock(ObjectProvider.class);
        ObjectProvider<io.micrometer.core.instrument.MeterRegistry> meterProvider = mock(ObjectProvider.class);
        when(regProvider.getIfAvailable()).thenReturn(registry);
        when(meterProvider.getIfAvailable()).thenReturn(meters);

        Resilience4jTelemetryConfig telemetry = new Resilience4jTelemetryConfig(regProvider, meterProvider);
        telemetry.afterPropertiesSet();

        CircuitBreaker cb = registry.circuitBreaker("EventCatalogueFeignClientgetPublishedUUID");
        cb.onError(0, java.util.concurrent.TimeUnit.MILLISECONDS, new RuntimeException("timeout"));
        cb.onError(0, java.util.concurrent.TimeUnit.MILLISECONDS, new RuntimeException("timeout"));

        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(meters.get("ticketflow.resilience.circuitbreaker.transitions")
                .tag("circuit", "EventCatalogueFeignClientgetPublishedUUID")
                .tag("to", "OPEN")
                .counter().count()).isEqualTo(1.0);
        assertThat(cb.tryAcquirePermission()).isFalse();
        assertThat(meters.get("ticketflow.resilience.circuitbreaker.fallback")
                .tag("circuit", "EventCatalogueFeignClientgetPublishedUUID")
                .counter().count()).isEqualTo(1.0);
    }
}
