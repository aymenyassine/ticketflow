package com.ticketflow.paymentservice.events;

import com.ticketflow.paymentservice.entities.PaymentOutboxEvent;
import com.ticketflow.paymentservice.repos.PaymentOutboxRepo;
import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.kafka.producer.DomainEventPublisher;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.lang.Nullable;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnProperty(name = "ticketflow.payment-outbox.enabled", havingValue = "true", matchIfMissing = true)
public class PaymentOutboxRelay {
    private static final Logger log = LoggerFactory.getLogger(PaymentOutboxRelay.class);

    private final PaymentOutboxRepo outbox;
    private final DomainEventPublisher publisher;
    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;
    private final String topic;
    private final String dlqTopic;
    private final int maxAttempts;
    private final @Nullable MeterRegistry meterRegistry;

    public PaymentOutboxRelay(
            PaymentOutboxRepo outbox,
            DomainEventPublisher publisher,
            KafkaTemplate<String, String> kafka,
            JsonMapper json,
            String topic,
            String dlqTopic,
            int maxAttempts) {
        this(outbox, publisher, kafka, json, topic, dlqTopic, maxAttempts, (MeterRegistry) null);
    }

    @Autowired
    public PaymentOutboxRelay(
            PaymentOutboxRepo outbox,
            DomainEventPublisher publisher,
            KafkaTemplate<String, String> kafka,
            JsonMapper json,
            @Value("${ticketflow.payment-outbox.topic:payment.events.v1}") String topic,
            @Value("${ticketflow.payment-outbox.dlq-topic:payment.events.v1.dlq}") String dlqTopic,
            @Value("${ticketflow.payment-outbox.max-attempts:5}") int maxAttempts,
            ObjectProvider<MeterRegistry> meterRegistryProvider) {
        this(outbox, publisher, kafka, json, topic, dlqTopic, maxAttempts, meterRegistryProvider.getIfAvailable());
    }

    PaymentOutboxRelay(
            PaymentOutboxRepo outbox,
            DomainEventPublisher publisher,
            KafkaTemplate<String, String> kafka,
            JsonMapper json,
            String topic,
            String dlqTopic,
            int maxAttempts,
            @Nullable MeterRegistry meterRegistry) {
        this.outbox = outbox;
        this.publisher = publisher;
        this.kafka = kafka;
        this.json = json;
        this.topic = topic;
        this.dlqTopic = dlqTopic;
        this.maxAttempts = Math.max(1, maxAttempts);
        this.meterRegistry = meterRegistry;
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
                    incrementMetric("ticketflow.kafka.dlq", dlqTopic, error);
                    return true;
                } catch (Exception dlqFailure) {
                    log.warn("DLQ publication not acknowledged for eventId={} topic={}", event.getEventId(), dlqTopic);
                    return false;
                }
            }
            incrementMetric("ticketflow.kafka.outbox.retry", topic, error);
            log.warn(
                    "Kafka did not acknowledge payment outbox event {} (attempt {}/{}). It will be retried. {}",
                    event.getEventId(),
                    attempts,
                    maxAttempts,
                    error);
            return false;
        }
    }

    private void incrementMetric(String name, String targetTopic, String reason) {
        if (meterRegistry != null) {
            meterRegistry.counter(name, "service", "payment-service", "topic", targetTopic, "reason", reason).increment();
        }
    }

}
