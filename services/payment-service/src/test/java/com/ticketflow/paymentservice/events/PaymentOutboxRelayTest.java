package com.ticketflow.paymentservice.events;

import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.kafka.producer.DomainEventPublisher;
import com.ticketflow.paymentservice.entities.PaymentOutboxEvent;
import com.ticketflow.paymentservice.repos.PaymentOutboxRepo;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PaymentOutboxRelayTest {
    private final PaymentOutboxRepo repo = mock(PaymentOutboxRepo.class);
    private final DomainEventPublisher publisher = mock(DomainEventPublisher.class);
    @SuppressWarnings("unchecked") private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final JsonMapper json = JsonMapper.builder().build();

    private PaymentOutboxEvent event() {
        UUID payment = UUID.randomUUID();
        return new PaymentOutboxEvent(UUID.randomUUID(), "PaymentSucceeded", 1, Instant.now(), payment,
                UUID.randomUUID(), "{\"paymentId\":\"" + payment + "\",\"bookingId\":\"" + UUID.randomUUID() + "\"}");
    }

    @Test void marksSentOnlyAfterAcknowledgement() {
        var event = event();
        when(repo.findTop50BySentAtIsNullAndDeadLetteredAtIsNullOrderByOccurredAtUtcAscEventIdAsc()).thenReturn(List.of(event));
        when(publisher.publish(eq("payment.events.v1"), any(DomainEvent.class))).thenReturn(CompletableFuture.completedFuture(null));
        relay(2).publishPending();

        ArgumentCaptor<DomainEvent<?>> captor = ArgumentCaptor.forClass(DomainEvent.class);
        verify(publisher).publish(eq("payment.events.v1"), captor.capture());
        DomainEvent<?> envelope = captor.getValue();
        assertEquals(event.getEventId(), envelope.eventId());
        assertEquals("PaymentSucceeded", envelope.eventType());
        assertEquals(1, envelope.version());
        assertEquals(event.getOccurredAtUtc(), envelope.occurredAtUtc());
        assertEquals(event.getAggregateId(), envelope.aggregateId());
        assertEquals(event.getCorrelationId(), envelope.correlationId());
        JsonNode payload = assertInstanceOf(JsonNode.class, envelope.payload());
        assertEquals(event.getAggregateId().toString(), payload.get("paymentId").asString());
        assertNotNull(payload.get("bookingId").asString());

        assertNotNull(event.getSentAt());
        assertNull(event.getDeadLetteredAt());
        assertEquals(0, event.getRetryCount());
    }

    @Test void failedMainAndDlqPublicationRemainRecoverable() {
        var first = event();
        var second = event();
        when(repo.findTop50BySentAtIsNullAndDeadLetteredAtIsNullOrderByOccurredAtUtcAscEventIdAsc()).thenReturn(List.of(first, second));
        when(publisher.publish(anyString(), any(DomainEvent.class)))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker unavailable")));
        when(kafka.send(eq("payment.events.v1.dlq"), anyString(), anyString()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker unavailable")));
        relay(1).publishPending();
        assertNull(first.getSentAt());
        assertNull(first.getDeadLetteredAt());
        assertEquals(1, first.getRetryCount());
        assertEquals(1, second.getRetryCount());
        verify(kafka, times(2)).send(eq("payment.events.v1.dlq"), anyString(), anyString());
    }

    @Test void marksDeadLetteredOnlyAfterDlqAcknowledgement() {
        var event = event();
        when(repo.findTop50BySentAtIsNullAndDeadLetteredAtIsNullOrderByOccurredAtUtcAscEventIdAsc()).thenReturn(List.of(event));
        when(publisher.publish(eq("payment.events.v1"), any(DomainEvent.class)))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker unavailable")));
        when(kafka.send(eq("payment.events.v1.dlq"), anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));
        relay(1).publishPending();
        assertNull(event.getSentAt());
        assertNotNull(event.getDeadLetteredAt());
    }

    @Test void malformedOutboxPayloadCanBeQuarantined() {
        var event = new PaymentOutboxEvent(UUID.randomUUID(), "PaymentSucceeded", 1, Instant.now(),
                UUID.randomUUID(), UUID.randomUUID(), "{broken");
        when(repo.findTop50BySentAtIsNullAndDeadLetteredAtIsNullOrderByOccurredAtUtcAscEventIdAsc()).thenReturn(List.of(event));
        when(kafka.send(eq("payment.events.v1.dlq"), anyString(), eq("{broken")))
                .thenReturn(CompletableFuture.completedFuture(null));
        relay(1).publishPending();
        assertNotNull(event.getDeadLetteredAt());
        verify(kafka).send(eq("payment.events.v1.dlq"), eq(event.getAggregateId().toString()), eq("{broken"));
    }

    @Test void boundedRetryIncrementsRetryCountAndRoutesToDlqOnMaxAttempts() {
        var event = event();
        when(repo.findTop50BySentAtIsNullAndDeadLetteredAtIsNullOrderByOccurredAtUtcAscEventIdAsc()).thenReturn(List.of(event));
        when(publisher.publish(eq("payment.events.v1"), any(DomainEvent.class)))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker unavailable")));
        when(kafka.send(eq("payment.events.v1.dlq"), eq(event.getAggregateId().toString()), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));

        var relay = relay(2);

        // Attempt 1 -> fails, increments retryCount, NOT dead-lettered yet
        relay.publishPending();
        assertEquals(1, event.getRetryCount());
        assertNull(event.getSentAt());
        assertNull(event.getDeadLetteredAt());
        assertNotNull(event.getLastError());
        verify(kafka, never()).send(eq("payment.events.v1.dlq"), anyString(), anyString());

        // Attempt 2 (maxAttempts = 2) -> fails, routes to DLQ and marks deadLetteredAt
        relay.publishPending();
        assertEquals(2, event.getRetryCount());
        assertNull(event.getSentAt());
        assertNotNull(event.getDeadLetteredAt());

        verify(publisher, times(2)).publish(eq("payment.events.v1"), any(DomainEvent.class));
        ArgumentCaptor<String> dlqCaptor = ArgumentCaptor.forClass(String.class);
        verify(kafka, times(1)).send(eq("payment.events.v1.dlq"), eq(event.getAggregateId().toString()), dlqCaptor.capture());

        JsonNode dlqEnvelope = json.readTree(dlqCaptor.getValue());
        assertEquals(event.getEventId().toString(), dlqEnvelope.get("eventId").asString());
        assertEquals(event.getAggregateId().toString(), dlqEnvelope.get("aggregateId").asString());
    }

    private PaymentOutboxRelay relay(int attempts) {
        return new PaymentOutboxRelay(repo, publisher, kafka, json,
                "payment.events.v1", "payment.events.v1.dlq", attempts);
    }
}
