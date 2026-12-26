package com.example.booking_service.events;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.example.booking_service.entities.OutboxEvent;
import com.example.booking_service.repos.OutboxEventRepo;
import com.ticketflow.kafka.producer.DomainEventPublisher;
import com.ticketflow.kafka.validation.DomainEventValidator;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class OutboxPublisherTest {

    private final OutboxEventRepo repo = mock(OutboxEventRepo.class);
    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private final DomainEventPublisher publisher = new DomainEventPublisher(kafka, json, new DomainEventValidator());

    private OutboxEvent event() {
        UUID bookingId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        return new OutboxEvent(
                UUID.randomUUID(),
                "BookingConfirmed",
                1,
                Instant.now(),
                bookingId,
                UUID.randomUUID(),
                "{\"bookingId\":\"" + bookingId + "\",\"customerId\":42,\"eventId\":\"" + eventId + "\",\"quantity\":2}"
        );
    }

    private OutboxPublisher relay(int maxAttempts) {
        return new OutboxPublisher(repo, publisher, kafka, json, "booking.events.v1", "booking.events.v1.dlq", maxAttempts);
    }

    @Test
    void marksSentOnlyAfterKafkaAcknowledgement() {
        var event = event();
        when(repo.findTop50BySentAtIsNullAndDeadLetteredAtIsNullOrderByOccurredAtUtcAscEventIdAsc())
                .thenReturn(List.of(event));
        when(kafka.send(eq("booking.events.v1"), eq(event.getAggregateId().toString()), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));

        relay(3).publishPending();

        ArgumentCaptor<String> bodyCaptor = ArgumentCaptor.forClass(String.class);
        verify(kafka).send(eq("booking.events.v1"), eq(event.getAggregateId().toString()), bodyCaptor.capture());
        JsonNode envelope = json.readTree(bodyCaptor.getValue());
        assertEquals(event.getEventId().toString(), envelope.get("eventId").asString());
        assertEquals("BookingConfirmed", envelope.get("eventType").asString());
        assertEquals(1, envelope.get("version").asInt());
        assertEquals(event.getAggregateId().toString(), envelope.get("aggregateId").asString());
        assertEquals(event.getCorrelationId().toString(), envelope.get("correlationId").asString());
        JsonNode payload = envelope.get("payload");
        assertEquals(event.getAggregateId().toString(), payload.get("bookingId").asString());
        assertEquals(42, payload.get("customerId").asInt());
        assertEquals(2, payload.get("quantity").asInt());

        assertNotNull(event.getSentAt());
        assertNull(event.getDeadLetteredAt());
        assertEquals(0, event.getRetryCount());
        verify(repo).save(event);
    }

    @Test
    void kafkaOutageLeavesOutboxPendingAndResumesOnRestart() {
        var event = event();
        when(repo.findTop50BySentAtIsNullAndDeadLetteredAtIsNullOrderByOccurredAtUtcAscEventIdAsc())
                .thenReturn(List.of(event));
        when(kafka.send(eq("booking.events.v1"), anyString(), anyString()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("kafka down")))
                .thenReturn(CompletableFuture.completedFuture(null));

        // First instance fails during Kafka outage
        relay(3).publishPending();
        assertNull(event.getSentAt());
        assertNull(event.getDeadLetteredAt());
        assertEquals(1, event.getRetryCount());
        assertNotNull(event.getLastError());

        // New relay instance (simulating service restart) picks up pending outbox row and succeeds
        relay(3).publishPending();
        assertNotNull(event.getSentAt());
        assertNull(event.getDeadLetteredAt());
        verify(kafka, times(2)).send(eq("booking.events.v1"), anyString(), anyString());
    }

    @Test
    void boundedRetryRoutesToDlqOnMaxAttempts() {
        var event = event();
        when(repo.findTop50BySentAtIsNullAndDeadLetteredAtIsNullOrderByOccurredAtUtcAscEventIdAsc())
                .thenReturn(List.of(event));
        when(kafka.send(eq("booking.events.v1"), anyString(), anyString()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker unavailable")));
        when(kafka.send(eq("booking.events.v1.dlq"), eq(event.getAggregateId().toString()), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));

        var publisherRelay = relay(2);
        publisherRelay.publishPending();
        assertEquals(1, event.getRetryCount());
        assertNull(event.getDeadLetteredAt());
        verify(kafka, never()).send(eq("booking.events.v1.dlq"), anyString(), anyString());

        publisherRelay.publishPending();
        assertEquals(2, event.getRetryCount());
        assertNull(event.getSentAt());
        assertNotNull(event.getDeadLetteredAt());
        verify(kafka).send(eq("booking.events.v1.dlq"), eq(event.getAggregateId().toString()), anyString());
    }

    @Test
    void failedMainAndDlqRemainRecoverable() {
        var event = event();
        when(repo.findTop50BySentAtIsNullAndDeadLetteredAtIsNullOrderByOccurredAtUtcAscEventIdAsc())
                .thenReturn(List.of(event));
        when(kafka.send(eq("booking.events.v1"), anyString(), anyString()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker down")));
        when(kafka.send(eq("booking.events.v1.dlq"), anyString(), anyString()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker down")));

        relay(1).publishPending();
        assertNull(event.getSentAt());
        assertNull(event.getDeadLetteredAt());
        assertEquals(1, event.getRetryCount());
    }
}
