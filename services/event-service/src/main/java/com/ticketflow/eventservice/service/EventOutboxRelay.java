package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.entities.OutboxEvent;
import com.ticketflow.eventservice.repos.OutboxEventRepo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
@ConditionalOnProperty(name = "ticketflow.event-outbox.enabled", matchIfMissing = true)
public class EventOutboxRelay {
    private static final Logger log = LoggerFactory.getLogger(EventOutboxRelay.class);

    private final OutboxEventRepo outbox;
    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;
    private final String topic;

    public EventOutboxRelay(OutboxEventRepo outbox, KafkaTemplate<String, String> kafka, JsonMapper json,
                            @Value("${ticketflow.event-outbox.topic:event.events.v1}") String topic) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.json = json;
        this.topic = topic;
    }

    @Scheduled(fixedDelayString = "${ticketflow.event-outbox.poll-interval:PT1S}")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void publishNext() {
        outbox.findFirstBySentAtIsNullOrderByOccurredAtUtcAscEventIdAsc().ifPresent(this::send);
    }

    private void send(OutboxEvent event) {
        var envelope = json.createObjectNode()
                .put("eventId", event.getEventId().toString())
                .put("eventType", event.getEventType())
                .put("version", event.getVersion())
                .put("occurredAtUtc", event.getOccurredAtUtc().toString())
                .put("aggregateId", event.getAggregateId().toString())
                .put("correlationId", event.getCorrelationId().toString());
        envelope.set("payload", json.readTree(event.getPayload()));

        try {
            kafka.send(topic, event.getAggregateId().toString(), json.writeValueAsString(envelope))
                    .get(8, TimeUnit.SECONDS);
            event.markSent(Instant.now());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException | KafkaException ex) {
            log.warn("Kafka did not acknowledge outbox event {}. It will be retried. {}",
                    event.getEventId(), ex.toString());
        }
    }
}
