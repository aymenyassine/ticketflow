package com.ticketflow.kafka.producer;

import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.kafka.validation.DomainEventValidator;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.lang.Nullable;
import tools.jackson.databind.json.JsonMapper;

public final class DomainEventPublisher {
    private static final String CORRELATION_HEADER = "X-Correlation-ID";
    private static final String CORRELATION_MDC_KEY = "correlationId";
    private static final Logger log = LoggerFactory.getLogger(DomainEventPublisher.class);
    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;
    private final DomainEventValidator validator;
    private final @Nullable MeterRegistry meterRegistry;

    public DomainEventPublisher(KafkaTemplate<String, String> kafka, JsonMapper json, DomainEventValidator validator) {
        this(kafka, json, validator, null);
    }

    public DomainEventPublisher(
            KafkaTemplate<String, String> kafka,
            JsonMapper json,
            DomainEventValidator validator,
            @Nullable MeterRegistry meterRegistry) {
        this.kafka = kafka;
        this.json = json;
        this.validator = validator;
        this.meterRegistry = meterRegistry;
    }

    public <T> CompletableFuture<SendResult<String, String>> publish(String topic, DomainEvent<T> event) {
        String body = json.writeValueAsString(event);
        validator.validate(body);
        String correlationId = event.correlationId().toString();
        String previousMdc = MDC.get(CORRELATION_MDC_KEY);
        MDC.put(CORRELATION_MDC_KEY, correlationId);
        try {
            log.info("Publishing eventId={} correlationId={} eventType={} topic={}",
                    event.eventId(), correlationId, event.eventType(), topic);
            if (meterRegistry != null) {
                meterRegistry.counter("ticketflow.kafka.publish", "topic", topic, "eventType", event.eventType()).increment();
            }
            ProducerRecord<String, String> record = new ProducerRecord<>(topic, event.aggregateId().toString(), body);
            record.headers().add(CORRELATION_HEADER, correlationId.getBytes(StandardCharsets.UTF_8));
            return kafka.send(record);
        } finally {
            if (previousMdc != null) {
                MDC.put(CORRELATION_MDC_KEY, previousMdc);
            } else {
                MDC.remove(CORRELATION_MDC_KEY);
            }
        }
    }
}
