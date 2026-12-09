package com.ticketflow.gatewayserver;

import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class PaymentGatewayRouteConfig {

    @Bean
    RouteLocator paymentServiceRoute(RouteLocatorBuilder builder) {
        return builder.routes()
                .route("payment-service-local", r -> r
                        .path("/payment-service/api/v1/**")
                        .filters(f -> f.stripPrefix(1))
                        .uri("lb://payment-service"))
                .build();
    }
}
