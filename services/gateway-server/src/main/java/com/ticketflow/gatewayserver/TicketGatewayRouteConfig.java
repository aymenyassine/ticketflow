package com.ticketflow.gatewayserver;

import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class TicketGatewayRouteConfig {

    @Bean
    RouteLocator ticketServiceRoute(RouteLocatorBuilder builder) {
        return builder.routes()
                .route("ticket-service-local", r -> r
                        .path("/ticket-service/api/v1/tickets/**")
                        .filters(f -> f.stripPrefix(1))
                        .uri("lb://ticket-service"))
                .build();
    }
}

