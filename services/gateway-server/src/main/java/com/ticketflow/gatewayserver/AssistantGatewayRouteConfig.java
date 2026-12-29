package com.ticketflow.gatewayserver;

import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AssistantGatewayRouteConfig {

    @Bean
    RouteLocator assistantServiceRoute(RouteLocatorBuilder builder) {
        return builder.routes()
                .route("ai-assistant-service-local", r -> r
                        .path("/ai-assistant-service/api/v1/assistant/**")
                        .filters(f -> f.stripPrefix(1))
                        .uri("lb://ai-assistant-service"))
                .build();
    }
}
