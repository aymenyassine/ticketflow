package com.ticketflow.gatewayserver;

import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class NotificationGatewayRouteConfig {

    @Bean
    RouteLocator notificationServiceRoute(RouteLocatorBuilder builder) {
        return builder.routes()
                .route("notification-service-local", r -> r
                        .path("/notification-service/api/v1/notifications/**")
                        .filters(f -> f.stripPrefix(1))
                        .uri("lb://notification-service"))
                .build();
    }
}
