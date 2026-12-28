package com.ticketflow.kafka.config;

import com.ticketflow.kafka.consumer.DomainEventReader;
import com.ticketflow.kafka.producer.DomainEventPublisher;
import com.ticketflow.kafka.validation.DomainEventValidator;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass;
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

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(MeterRegistry.class)
    static class MeteredPublisherConfiguration {
        @Bean
        @ConditionalOnMissingBean
        DomainEventPublisher domainEventPublisher(KafkaTemplate<String, String> kafka, JsonMapper json,
                                                  DomainEventValidator validator,
                                                  ObjectProvider<MeterRegistry> meterRegistryProvider) {
            return new DomainEventPublisher(kafka, json, validator, meterRegistryProvider.getIfAvailable());
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnMissingClass("io.micrometer.core.instrument.MeterRegistry")
    static class BasicPublisherConfiguration {
        @Bean
        @ConditionalOnMissingBean
        DomainEventPublisher domainEventPublisher(KafkaTemplate<String, String> kafka, JsonMapper json,
                                                  DomainEventValidator validator) {
            return new DomainEventPublisher(kafka, json, validator);
        }
    }
}
