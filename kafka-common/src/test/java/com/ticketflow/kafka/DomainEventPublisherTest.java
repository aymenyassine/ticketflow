package com.ticketflow.kafka;

import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.kafka.producer.DomainEventPublisher;
import com.ticketflow.kafka.validation.DomainEventValidator;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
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
        when(kafka.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker unavailable")));
        var future = new DomainEventPublisher(kafka, JsonMapper.builder().build(),
                new DomainEventValidator()).publish("payment.events.v1", event);
        assertTrue(future.isCompletedExceptionally());
        verify(kafka).send(argThat((ProducerRecord<String, String> rec) -> {
            var corrHeader = rec.headers().lastHeader("X-Correlation-ID");
            return "payment.events.v1".equals(rec.topic())
                    && aggregate.toString().equals(rec.key())
                    && rec.value().contains(event.eventId().toString())
                    && rec.value().contains("PaymentSucceeded")
                    && corrHeader != null
                    && event.correlationId().toString().equals(new String(corrHeader.value(), StandardCharsets.UTF_8));
        }));
    }
}
