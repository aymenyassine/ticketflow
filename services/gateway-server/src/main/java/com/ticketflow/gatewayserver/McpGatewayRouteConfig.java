package com.ticketflow.gatewayserver;

import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class McpGatewayRouteConfig {

    @Bean
    RouteLocator mcpServiceRoute(RouteLocatorBuilder builder) {
        return builder.routes()
                .route("mcp-server-local", r -> r
                        .path("/mcp-server/api/v1/mcp/**", "/mcp-server/mcp")
                        .filters(f -> f.stripPrefix(1))
                        .uri("lb://mcp-server"))
                .build();
    }
}
