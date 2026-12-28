package com.ticketflow.security.observability;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Attaches Resilience4J circuit-breaker state transition and fallback/open-circuit Micrometer counters
 * without turning fallbacks into business successes.
 */
public class Resilience4jTelemetryConfig implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(Resilience4jTelemetryConfig.class);

    private final ObjectProvider<CircuitBreakerRegistry> registryProvider;
    private final ObjectProvider<MeterRegistry> meterRegistryProvider;

    public Resilience4jTelemetryConfig(
            ObjectProvider<CircuitBreakerRegistry> registryProvider,
            ObjectProvider<MeterRegistry> meterRegistryProvider) {
        this.registryProvider = registryProvider;
        this.meterRegistryProvider = meterRegistryProvider;
    }

    @Override
    public void afterPropertiesSet() {
        CircuitBreakerRegistry registry = registryProvider.getIfAvailable();
        if (registry == null) {
            return;
        }
        registry.getAllCircuitBreakers().forEach(this::attachListeners);
        registry.getEventPublisher().onEntryAdded(event -> attachListeners(event.getAddedEntry()));
    }

    private void attachListeners(CircuitBreaker cb) {
        cb.getEventPublisher()
                .onStateTransition(event -> {
                    var transition = event.getStateTransition();
                    log.warn("CircuitBreaker state transition circuit={} from={} to={} correlationId={}",
                            cb.getName(), transition.getFromState(), transition.getToState(),
                            CorrelationContext.currentIfPresent());
                    MeterRegistry meters = meterRegistryProvider.getIfAvailable();
                    if (meters != null) {
                        meters.counter("ticketflow.resilience.circuitbreaker.transitions",
                                "circuit", cb.getName(),
                                "from", transition.getFromState().name(),
                                "to", transition.getToState().name()).increment();
                    }
                })
                .onCallNotPermitted(event -> {
                    MeterRegistry meters = meterRegistryProvider.getIfAvailable();
                    if (meters != null) {
                        meters.counter("ticketflow.resilience.circuitbreaker.fallback",
                                "circuit", cb.getName(),
                                "reason", CallNotPermittedException.class.getSimpleName()).increment();
                    }
                })
                .onError(event -> {
                    MeterRegistry meters = meterRegistryProvider.getIfAvailable();
                    if (meters != null) {
                        meters.counter("ticketflow.resilience.circuitbreaker.errors",
                                "circuit", cb.getName(),
                                "exception", event.getThrowable().getClass().getSimpleName()).increment();
                    }
                });
    }
}
