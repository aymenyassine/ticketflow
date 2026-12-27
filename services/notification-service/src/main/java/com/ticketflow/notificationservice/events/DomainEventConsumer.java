package com.ticketflow.notificationservice.events;

import com.ticketflow.kafka.constants.KafkaTopics;
import com.ticketflow.kafka.consumer.DomainEventReader;
import com.ticketflow.kafka.exceptions.InvalidEventException;
import com.ticketflow.notificationservice.exceptions.MissingRecipientException;
import com.ticketflow.notificationservice.service.NotificationService;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.BackOff;
import org.springframework.kafka.annotation.DltHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.lang.Nullable;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnProperty(name = "ticketflow.notification.consumer.enabled", havingValue = "true", matchIfMissing = true)
public class DomainEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(DomainEventConsumer.class);

    private final NotificationService notificationService;
    private final DomainEventReader reader;
    private final JsonMapper json;
    private final @Nullable MeterRegistry meterRegistry;

    public DomainEventConsumer(NotificationService notificationService, DomainEventReader reader, JsonMapper json) {
        this(notificationService, reader, json, (MeterRegistry) null);
    }

    @Autowired
    public DomainEventConsumer(
            NotificationService notificationService,
            DomainEventReader reader,
            JsonMapper json,
            ObjectProvider<MeterRegistry> meterRegistryProvider) {
        this(notificationService, reader, json, meterRegistryProvider.getIfAvailable());
    }

    DomainEventConsumer(
            NotificationService notificationService,
            DomainEventReader reader,
            JsonMapper json,
            @Nullable MeterRegistry meterRegistry) {
        this.notificationService = notificationService;
        this.reader = reader;
        this.json = json;
        this.meterRegistry = meterRegistry;
    }

    @RetryableTopic(
            attempts = "${ticketflow.notification.retry.attempts:3}",
            backOff = @BackOff(delay = 1000, multiplier = 2),
            exclude = {InvalidEventException.class, MissingRecipientException.class},
            retryTopicSuffix = ".notification.retry",
            dltTopicSuffix = ".notification.dlq",
            traversingCauses = "true",
            autoCreateTopics = "true",
            numPartitions = "3",
            replicationFactor = "1")
    @KafkaListener(
            topics = {KafkaTopics.BOOKING, KafkaTopics.PAYMENT, KafkaTopics.TICKET, KafkaTopics.EVENT},
            groupId = "${spring.kafka.consumer.group-id:notification-service}")
    public void onDomainEvent(String message) {
        var event = reader.read(message);
        try (var ignored = DomainEventReader.correlationScope(event)) {
            notificationService.handleDomainEvent(event);
        }
    }

    @DltHandler
    public void onDeadLetter(String message, @Header(KafkaHeaders.RECEIVED_TOPIC) String topic) {
        UUID eventId = extractEventId(message);
        if (eventId != null) {
            notificationService.markDeadLettered(eventId);
        }
        if (meterRegistry != null) {
            meterRegistry.counter("ticketflow.kafka.dlq", "service", "notification-service", "topic", topic).increment();
        }
        log.error("Notification event routed to DLQ topic={} eventId={}", topic, eventId);
    }

    private UUID extractEventId(String message) {
        try {
            JsonNode node = json.readTree(message);
            String rawId = node.path("eventId").asString(null);
            return rawId != null ? UUID.fromString(rawId) : null;
        } catch (Exception ex) {
            return null;
        }
    }
}
