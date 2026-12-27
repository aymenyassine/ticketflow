package com.ticketflow.gatewayserver;

import com.ticketflow.security.observability.CorrelationContext;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * WebFlux filter that accepts or generates X-Correlation-ID, sanitizes it,
 * propagates it to downstream routes and response headers, and cleans up MDC.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class GatewayCorrelationFilter implements WebFilter {

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String raw = exchange.getRequest().getHeaders().getFirst(CorrelationContext.HEADER);
        String correlationId = CorrelationContext.resolveOrGenerate(raw);

        var mutatedRequest = exchange.getRequest().mutate()
                .headers(headers -> headers.set(CorrelationContext.HEADER, correlationId))
                .build();
        var mutatedExchange = exchange.mutate().request(mutatedRequest).build();
        mutatedExchange.getResponse().getHeaders().set(CorrelationContext.HEADER, correlationId);

        CorrelationContext.set(correlationId);
        return chain.filter(mutatedExchange)
                .doFinally(signal -> CorrelationContext.clear());
    }
}
