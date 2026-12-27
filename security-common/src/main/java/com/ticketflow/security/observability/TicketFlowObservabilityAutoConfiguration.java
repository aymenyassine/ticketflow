package com.ticketflow.security.observability;

import com.ticketflow.security.audit.AuditService;
import feign.RequestInterceptor;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Auto-configuration for TicketFlow correlation ID propagation, business audit service,
 * and Resilience4J circuit-breaker telemetry.
 */
@AutoConfiguration
public class TicketFlowObservabilityAutoConfiguration {

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(MeterRegistry.class)
    static class MeteredAuditConfiguration {
        @Bean
        @ConditionalOnMissingBean
        AuditService auditService(ObjectProvider<MeterRegistry> meterRegistryProvider) {
            return new AuditService(meterRegistryProvider.getIfAvailable());
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnMissingClass("io.micrometer.core.instrument.MeterRegistry")
    static class BasicAuditConfiguration {
        @Bean
        @ConditionalOnMissingBean
        AuditService auditService() {
            return new AuditService();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    static class ServletCorrelationConfiguration {
        @Bean
        @ConditionalOnMissingBean
        CorrelationIdFilter correlationIdFilter() {
            return new CorrelationIdFilter();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(RequestInterceptor.class)
    static class FeignCorrelationConfiguration {
        @Bean
        @ConditionalOnMissingBean(CorrelationFeignInterceptor.class)
        CorrelationFeignInterceptor correlationFeignInterceptor() {
            return new CorrelationFeignInterceptor();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass({CircuitBreakerRegistry.class, MeterRegistry.class})
    static class Resilience4jConfiguration {
        @Bean
        @ConditionalOnMissingBean
        Resilience4jTelemetryConfig resilience4jTelemetryConfig(
                ObjectProvider<CircuitBreakerRegistry> registryProvider,
                ObjectProvider<MeterRegistry> meterRegistryProvider) {
            return new Resilience4jTelemetryConfig(registryProvider, meterRegistryProvider);
        }
    }
}
