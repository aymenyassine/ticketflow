package com.ticketflow.gatewayserver;

import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import static org.junit.jupiter.api.Assertions.assertEquals;

class RouteRateLimitTest {
    @Test void routesHaveSeparateBudgets() {
        var limit = new RouteRateLimit(1);
        assertEquals(HttpStatus.OK, call(limit, "customer"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, call(limit, "customer"));
        assertEquals(HttpStatus.OK, call(limit, "booking"));
    }

    private HttpStatus call(RouteRateLimit limit, String routeId) {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/").build());
        var route = Route.async().id(routeId).uri(URI.create("http://localhost")).predicate(e -> true).build();
        exchange.getAttributes().put(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR, route);
        limit.filter(exchange, e -> {
            e.getResponse().setStatusCode(HttpStatus.OK);
            return e.getResponse().setComplete();
        }).block();
        return HttpStatus.valueOf(exchange.getResponse().getStatusCode().value());
    }
}
