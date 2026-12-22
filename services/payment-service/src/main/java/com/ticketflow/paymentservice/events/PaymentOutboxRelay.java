package com.ticketflow.paymentservice.events;

import com.ticketflow.paymentservice.entities.PaymentOutboxEvent;
import com.ticketflow.paymentservice.repos.PaymentOutboxRepo;
import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.kafka.producer.DomainEventPublisher;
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
    private final DomainEventPublisher publisher;
    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;
    private final String topic;
    private final String dlqTopic;
    private final int maxAttempts;

    public PaymentOutboxRelay(
            PaymentOutboxRepo outbox,
            DomainEventPublisher publisher,
            KafkaTemplate<String, String> kafka,
            JsonMapper json,
            String topic) {
        this(outbox, publisher, kafka, json, topic, DEFAULT_DLQ_TOPIC, DEFAULT_MAX_ATTEMPTS);
    }

    @Autowired
    public PaymentOutboxRelay(
            PaymentOutboxRepo outbox,
            DomainEventPublisher publisher,
            KafkaTemplate<String, String> kafka,
            JsonMapper json,
            @Value("${ticketflow.payment-outbox.topic:payment.events.v1}") String topic,
            @Value("${ticketflow.payment-outbox.dlq-topic:payment.events.v1.dlq}") String dlqTopic,
            @Value("${ticketflow.payment-outbox.max-attempts:5}") int maxAttempts) {
        this.outbox = outbox;
        this.publisher = publisher;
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
            send(event);
        }
    }

    private boolean send(PaymentOutboxEvent event) {
        String key = event.getAggregateId().toString();
        String original = event.getPayloadJson();
        try {
            var envelope = DomainEvent.fromOutbox(event.getEventId(), event.getEventType(), event.getVersion(),
                    event.getOccurredAtUtc(), event.getAggregateId(), event.getCorrelationId(), json.readTree(event.getPayloadJson()));
            original = json.writeValueAsString(envelope);
            publisher.publish(topic, envelope).get(8, TimeUnit.SECONDS);
            event.markSent(Instant.now());
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception ex) {
            String error = ex.getClass().getSimpleName();
            int attempts = event.recordFailure(error);
            if (attempts >= maxAttempts) {
                log.error(
                        "Payment outbox event {} reached max attempts ({}). Routing to DLQ {}. {}",
                        event.getEventId(),
                        maxAttempts,
                        dlqTopic,
                        error);
                try {
                    kafka.send(dlqTopic, key, original).get(5, TimeUnit.SECONDS);
                    event.markDeadLettered(Instant.now(), error);
                    return true;
                } catch (Exception dlqFailure) {
                    log.warn("DLQ publication not acknowledged for eventId={} topic={}", event.getEventId(), dlqTopic);
                    return false;
                }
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

}
