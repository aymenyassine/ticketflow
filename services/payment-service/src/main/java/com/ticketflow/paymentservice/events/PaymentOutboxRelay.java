package com.ticketflow.paymentservice.events;

import com.ticketflow.paymentservice.entities.PaymentOutboxEvent;
import com.ticketflow.paymentservice.repos.PaymentOutboxRepo;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnProperty(name = "ticketflow.payment-outbox.enabled", havingValue = "true", matchIfMissing = true)
public class PaymentOutboxRelay {
    private static final Logger log = LoggerFactory.getLogger(PaymentOutboxRelay.class);
    private static final String DEFAULT_DLQ_TOPIC = "payment.events.v1.dlq";
    private static final int DEFAULT_MAX_ATTEMPTS = 5;

    private final PaymentOutboxRepo outbox;
    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;
    private final String topic;
    private final String dlqTopic;
    private final int maxAttempts;

    public PaymentOutboxRelay(
            PaymentOutboxRepo outbox,
            KafkaTemplate<String, String> kafka,
            JsonMapper json,
            String topic) {
        this(outbox, kafka, json, topic, DEFAULT_DLQ_TOPIC, DEFAULT_MAX_ATTEMPTS);
    }

    @Autowired
    public PaymentOutboxRelay(
            PaymentOutboxRepo outbox,
            KafkaTemplate<String, String> kafka,
            JsonMapper json,
            @Value("${ticketflow.payment-outbox.topic:payment.events.v1}") String topic,
            @Value("${ticketflow.payment-outbox.dlq-topic:payment.events.v1.dlq}") String dlqTopic,
            @Value("${ticketflow.payment-outbox.max-attempts:5}") int maxAttempts) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.json = json;
        this.topic = topic;
        this.dlqTopic = dlqTopic;
        this.maxAttempts = Math.max(1, maxAttempts);
    }

    @Scheduled(fixedDelayString = "${ticketflow.payment-outbox.delay:PT1S}")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void publishPending() {
        List<PaymentOutboxEvent> pending =
                outbox.findTop50BySentAtIsNullAndDeadLetteredAtIsNullOrderByOccurredAtUtcAscEventIdAsc();
        for (PaymentOutboxEvent event : pending) {
            if (!send(event)) {
                break;
            }
        }
    }

    private boolean send(PaymentOutboxEvent event) {
        var envelope = json.createObjectNode()
                .put("eventId", event.getEventId().toString())
                .put("eventType", event.getEventType())
                .put("version", event.getVersion())
                .put("occurredAtUtc", event.getOccurredAtUtc().toString())
                .put("aggregateId", event.getAggregateId().toString())
                .put("correlationId", event.getCorrelationId().toString());
        envelope.set("payload", json.readTree(event.getPayloadJson()));

        String key = event.getAggregateId().toString();
        String serialized = json.writeValueAsString(envelope);

        try {
            kafka.send(topic, key, serialized).get(8, TimeUnit.SECONDS);
            event.markSent(Instant.now());
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException | TimeoutException | KafkaException ex) {
            String error = ex.getMessage() != null ? ex.getMessage() : ex.toString();
            int attempts = event.recordFailure(error);
            if (attempts >= maxAttempts) {
                log.error(
                        "Payment outbox event {} reached max attempts ({}). Routing to DLQ {}. {}",
                        event.getEventId(),
                        maxAttempts,
                        dlqTopic,
                        error);
                publishToDlqBestEffort(event.getEventId(), key, serialized);
                event.markDeadLettered(Instant.now(), error);
                return true;
            }
            log.warn(
                    "Kafka did not acknowledge payment outbox event {} (attempt {}/{}). It will be retried. {}",
                    event.getEventId(),
                    attempts,
                    maxAttempts,
                    error);
            return false;
        }
    }

    private void publishToDlqBestEffort(java.util.UUID eventId, String key, String serialized) {
        try {
            kafka.send(dlqTopic, key, serialized).get(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted while publishing payment outbox event {} to DLQ {}", eventId, dlqTopic);
        } catch (Exception ex) {
            log.warn("Failed to publish payment outbox event {} to DLQ {}: {}", eventId, dlqTopic, ex.toString());
        }
    }
}
