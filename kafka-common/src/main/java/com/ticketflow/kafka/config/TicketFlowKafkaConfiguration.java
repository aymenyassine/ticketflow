package com.ticketflow.kafka.config;

import com.ticketflow.kafka.consumer.DomainEventReader;
import com.ticketflow.kafka.producer.DomainEventPublisher;
import com.ticketflow.kafka.validation.DomainEventValidator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "ticketflow.kafka.enabled", havingValue = "true", matchIfMissing = true)
public class TicketFlowKafkaConfiguration {
    @Bean DomainEventValidator domainEventValidator() { return new DomainEventValidator(); }
    @Bean DomainEventReader domainEventReader(JsonMapper json, DomainEventValidator validator) {
        return new DomainEventReader(json, validator);
    }
    @Bean DomainEventPublisher domainEventPublisher(KafkaTemplate<String, String> kafka, JsonMapper json,
                                                     DomainEventValidator validator) {
        return new DomainEventPublisher(kafka, json, validator);
    }
}
