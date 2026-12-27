package com.ticketflow.eventservice.security;

import com.ticketflow.eventservice.controllers.EventInternalController;
import com.ticketflow.security.TicketFlowJwt;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

@Configuration
@PropertySource("classpath:ticketflow-security.properties")
public class SecurityConfig {
    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http) throws Exception {
        String holds = EventInternalController.HOLDS;
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(routes -> routes
                    .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                    .requestMatchers(HttpMethod.GET, "/actuator/metrics", "/actuator/metrics/**").hasRole("ADMIN")
                    .requestMatchers(HttpMethod.GET, "/api/v1/events", "/api/v1/events/*").permitAll()
                    .requestMatchers("/api/v1/admin/events", "/api/v1/admin/events/**").hasAnyRole("ORGANISATEUR", "ADMIN")
                    .requestMatchers(HttpMethod.POST, holds, holds + "/{holdId}/commit",
                            holds + "/{holdId}/reverse-commit").access(bookingInventory())
                    .requestMatchers(HttpMethod.DELETE, holds + "/{holdId}").access(bookingInventory())
                    .requestMatchers("/internal/**").denyAll()
                    .anyRequest().denyAll())
                .oauth2ResourceServer(server -> server.jwt(jwt -> jwt.jwtAuthenticationConverter(TicketFlowJwt.converter())))
                .build();
    }

    private AuthorizationManager<RequestAuthorizationContext> bookingInventory() {
        return (authentication, context) -> new AuthorizationDecision(
                authentication.get() instanceof JwtAuthenticationToken jwt
                        && "booking-service".equals(jwt.getToken().getClaimAsString("azp"))
                        && jwt.getAuthorities().stream()
                                .anyMatch(authority -> "SCOPE_event:inventory".equals(authority.getAuthority())));
    }
}
