package com.ticketflow.ticketservice;

import com.ticketflow.security.TicketFlowJwt;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@PropertySource("classpath:ticketflow-security.properties")
public class SecurityConfig {
    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http) throws Exception {
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(routes -> routes
                    .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                    .requestMatchers(HttpMethod.GET, "/actuator/metrics", "/actuator/metrics/**",
                            "/actuator/circuitbreakers", "/actuator/circuitbreakers/**").hasRole("ADMIN")
                    .requestMatchers(HttpMethod.GET, "/internal/v1/bookings/*/ticket-usage").access(
                            AuthorizationManagers.allOf(
                                    AuthorizationManagers.anyOf(
                                            AuthorityAuthorizationManager.hasAuthority("SCOPE_ticket:internal"),
                                            AuthorityAuthorizationManager.hasAuthority("SCOPE_event:inventory")),
                                    (authentication, context) -> new org.springframework.security.authorization.AuthorizationDecision(
                                            authentication.get().getPrincipal() instanceof org.springframework.security.oauth2.jwt.Jwt jwt
                                            && "booking-service".equals(jwt.getClaimAsString("azp")))))
                    .requestMatchers(HttpMethod.POST, "/internal/v1/bookings/*/tickets/cancel").access(
                            AuthorizationManagers.allOf(
                                    AuthorizationManagers.anyOf(
                                            AuthorityAuthorizationManager.hasAuthority("SCOPE_ticket:internal"),
                                            AuthorityAuthorizationManager.hasAuthority("SCOPE_event:inventory")),
                                    (authentication, context) -> new org.springframework.security.authorization.AuthorizationDecision(
                                            authentication.get().getPrincipal() instanceof org.springframework.security.oauth2.jwt.Jwt jwt
                                            && "booking-service".equals(jwt.getClaimAsString("azp")))))
                    .requestMatchers(HttpMethod.GET, "/api/v1/tickets/me").hasRole("CLIENT")
                    .requestMatchers(HttpMethod.POST, "/api/v1/tickets/verify").hasRole("STAFF")
                    .anyRequest().denyAll())
                .oauth2ResourceServer(server -> server.jwt(jwt -> jwt.jwtAuthenticationConverter(TicketFlowJwt.converter())))
                .build();
    }
}

