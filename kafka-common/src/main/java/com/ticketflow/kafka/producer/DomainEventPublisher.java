package com.ticketflow.kafka.producer;

import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.kafka.validation.DomainEventValidator;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import tools.jackson.databind.json.JsonMapper;

public final class DomainEventPublisher {
    private static final Logger log = LoggerFactory.getLogger(DomainEventPublisher.class);
    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;
    private final DomainEventValidator validator;

    public DomainEventPublisher(KafkaTemplate<String, String> kafka, JsonMapper json, DomainEventValidator validator) {
        this.kafka = kafka;
        this.json = json;
        this.validator = validator;
    }

    public <T> CompletableFuture<SendResult<String, String>> publish(String topic, DomainEvent<T> event) {
        String body = json.writeValueAsString(event);
        validator.validate(body);
        log.info("Publishing eventId={} correlationId={} eventType={} topic={}",
                event.eventId(), event.correlationId(), event.eventType(), topic);
        return kafka.send(topic, event.aggregateId().toString(), body);
    }
}
