package com.ticketflow.kafka;

import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.kafka.producer.DomainEventPublisher;
import com.ticketflow.kafka.validation.DomainEventValidator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DomainEventPublisherTest {
    @Test void sendsValidatedEnvelopeWithAggregateKeyAndPropagatesFailure() {
        @SuppressWarnings("unchecked") KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        UUID aggregate = UUID.randomUUID();
        var event = DomainEvent.create("PaymentSucceeded", aggregate, UUID.randomUUID(),
                Map.of("paymentId", aggregate.toString(), "bookingId", UUID.randomUUID().toString()));
        when(kafka.send(eq("payment.events.v1"), eq(aggregate.toString()), anyString()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker unavailable")));
        var future = new DomainEventPublisher(kafka, JsonMapper.builder().build(),
                new DomainEventValidator()).publish("payment.events.v1", event);
        assertTrue(future.isCompletedExceptionally());
        verify(kafka).send(eq("payment.events.v1"), eq(aggregate.toString()),
                argThat(body -> body.contains(event.eventId().toString()) && body.contains("PaymentSucceeded")));
    }
}
