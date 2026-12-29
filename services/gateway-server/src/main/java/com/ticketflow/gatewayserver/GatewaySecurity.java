package com.ticketflow.gatewayserver;

import com.ticketflow.security.TicketFlowJwt;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverterAdapter;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

@Configuration
@PropertySource("classpath:ticketflow-security.properties")
public class GatewaySecurity {
    @Bean
    SecurityWebFilterChain gatewayFilterChain(ServerHttpSecurity http,
            @Value("${ticketflow.web-origin:http://localhost:4200}") String webOrigin) {
        var cors = new CorsConfiguration();
        cors.setAllowedOrigins(List.of(webOrigin));
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE"));
        cors.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Correlation-ID"));
        var origins = new UrlBasedCorsConfigurationSource();
        origins.registerCorsConfiguration("/**", cors);
        var jwtConverter = new ReactiveJwtAuthenticationConverterAdapter(TicketFlowJwt.converter());
        return http.csrf(ServerHttpSecurity.CsrfSpec::disable)
                .cors(settings -> settings.configurationSource(origins))
                .authorizeExchange(routes -> routes
                    .pathMatchers(HttpMethod.GET, "/actuator/health", "/event-service/api/v1/events",
                            "/event-service/api/v1/events/*").permitAll()
                    .pathMatchers("/actuator/metrics", "/actuator/metrics/**",
                            "/api/v1/admin/health-dashboard", "/api/v1/admin/audit").hasRole("ADMIN")
                    .pathMatchers(HttpMethod.POST, "/payment-service/api/v1/payments/webhooks/provider").permitAll()
                    .pathMatchers("/customer-service/api/v1/customers/me",
                            "/customer-service/api/v1/customers/me/preferences").hasRole("CLIENT")
                    .pathMatchers("/customer-service/api/v1/customers", "/customer-service/api/v1/customers/**").hasRole("ADMIN")
                    .pathMatchers("/event-service/api/v1/admin/events", "/event-service/api/v1/admin/events/**")
                        .hasAnyRole("ORGANISATEUR", "ADMIN")
                    .pathMatchers("/booking-service/api/v1/bookings", "/booking-service/api/v1/bookings/**").hasRole("CLIENT")
                    // TF-031 — rapports organisateur et administrateur
                    .pathMatchers("/booking-service/api/v1/reports", "/booking-service/api/v1/reports/**")
                        .hasAnyRole("ORGANISATEUR", "ADMIN")
                    .pathMatchers("/payment-service/api/v1/payments/attempts",
                            "/payment-service/api/v1/payments/attempts/**").hasRole("CLIENT")
                    .pathMatchers(HttpMethod.GET, "/ticket-service/api/v1/tickets/me").hasRole("CLIENT")
                    .pathMatchers(HttpMethod.GET, "/notification-service/api/v1/notifications/me").hasRole("CLIENT")
                    .pathMatchers(HttpMethod.POST, "/ticket-service/api/v1/tickets/verify").hasRole("STAFF")
                    .pathMatchers(HttpMethod.GET, "/mcp-server/api/v1/mcp/tools").permitAll()
                    .pathMatchers(HttpMethod.POST, "/mcp-server/api/v1/mcp/tools/search_public_events",
                            "/mcp-server/api/v1/mcp/tools/get_public_event",
                            "/mcp-server/mcp").permitAll()
                    .pathMatchers(HttpMethod.POST, "/mcp-server/api/v1/mcp/tools/get_my_bookings",
                            "/mcp-server/api/v1/mcp/tools/get_booking_status").hasRole("CLIENT")
                    .pathMatchers(HttpMethod.POST, "/ai-assistant-service/api/v1/assistant/telegram/webhook").permitAll()
                    .pathMatchers("/ai-assistant-service/api/v1/assistant/**").hasRole("CLIENT")
                    .anyExchange().denyAll())
                .oauth2ResourceServer(server -> server.jwt(jwt -> jwt.jwtAuthenticationConverter(jwtConverter)))
                .build();
    }
}
