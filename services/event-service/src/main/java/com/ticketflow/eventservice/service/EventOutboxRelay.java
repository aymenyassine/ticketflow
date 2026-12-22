package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.entities.OutboxEvent;
import com.ticketflow.eventservice.repos.OutboxEventRepo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.KafkaException;
import com.ticketflow.kafka.exceptions.InvalidEventException;
import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.kafka.producer.DomainEventPublisher;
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
    private final DomainEventPublisher publisher;
    private final JsonMapper json;
    private final String topic;

    public EventOutboxRelay(OutboxEventRepo outbox, DomainEventPublisher publisher, JsonMapper json,
                            @Value("${ticketflow.event-outbox.topic:event.events.v1}") String topic) {
        this.outbox = outbox;
        this.publisher = publisher;
        this.json = json;
        this.topic = topic;
    }

    @Scheduled(fixedDelayString = "${ticketflow.event-outbox.poll-interval:PT1S}")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void publishNext() {
        outbox.findFirstBySentAtIsNullOrderByOccurredAtUtcAscEventIdAsc().ifPresent(this::send);
    }

    private void send(OutboxEvent event) {
        try {
            var envelope = DomainEvent.fromOutbox(event.getEventId(), event.getEventType(), event.getVersion(),
                    event.getOccurredAtUtc(), event.getAggregateId(), event.getCorrelationId(), json.readTree(event.getPayload()));
            publisher.publish(topic, envelope)
                    .get(8, TimeUnit.SECONDS);
            event.markSent(Instant.now());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException | KafkaException | InvalidEventException ex) {
            log.warn("Kafka did not acknowledge outbox event {}. It will be retried. {}",
                    event.getEventId(), ex.getClass().getSimpleName());
        }
    }
}
