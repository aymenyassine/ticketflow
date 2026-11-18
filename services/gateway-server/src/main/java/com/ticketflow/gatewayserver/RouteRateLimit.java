package com.ticketflow.gatewayserver;

import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** One bounded, per-minute budget per configured route on this gateway instance. */
@Component
public class RouteRateLimit implements GlobalFilter {
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final int limit;

    public RouteRateLimit(@Value("${ticketflow.requests-per-route-per-minute:600}") int limit) {
        this.limit = limit;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        Route route = exchange.getRequiredAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
        long minute = Instant.now().getEpochSecond() / 60;
        Window window = windows.compute(route.getId(), (id, old) ->
                old == null || old.minute() != minute ? new Window(minute, 1)
                        : new Window(minute, Math.min(old.count() + 1, limit + 1)));
        if (window.count() > limit) {
            exchange.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
            return exchange.getResponse().setComplete();
        }
        return chain.filter(exchange);
    }

    private record Window(long minute, int count) {}
}
