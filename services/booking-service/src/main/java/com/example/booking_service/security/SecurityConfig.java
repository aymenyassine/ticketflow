package com.example.booking_service.security;

import com.ticketflow.security.TicketFlowJwt;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@PropertySource("classpath:ticketflow-security.properties")
public class SecurityConfig {
    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http) throws Exception {
        // Ticket shares the legacy internal scope but may only read confirmed bookings.
        AuthorizationManager<RequestAuthorizationContext> internal = AuthorizationManagers.allOf(
                AuthorityAuthorizationManager.hasAuthority("SCOPE_booking:internal"),
                (auth, context) -> new AuthorizationDecision(!(auth.get().getPrincipal() instanceof Jwt jwt)
                        || !"ticket-service".equals(jwt.getClaimAsString("azp"))));
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(routes -> routes
                    .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                    .requestMatchers(HttpMethod.GET, "/actuator/metrics", "/actuator/metrics/**",
                            "/actuator/circuitbreakers", "/actuator/circuitbreakers/**").hasRole("ADMIN")
                    .requestMatchers(HttpMethod.GET, "/internal/v1/bookings/customers/*/obligations").access(
                            AuthorizationManagers.anyOf(AuthorityAuthorizationManager.hasRole("ADMIN"),
                                    AuthorizationManagers.allOf(AuthorityAuthorizationManager.hasRole("CLIENT"),
                                            AuthorityAuthorizationManager.hasAuthority("SCOPE_customer:self"))))
                    .requestMatchers(HttpMethod.GET, "/internal/v1/bookings/*/payable").access(
                            AuthorizationManagers.anyOf(AuthorityAuthorizationManager.hasRole("ADMIN"),
                                    internal,
                                    AuthorizationManagers.allOf(AuthorityAuthorizationManager.hasRole("CLIENT"),
                                            AuthorityAuthorizationManager.hasAuthority("SCOPE_customer:self"))))
                    .requestMatchers(HttpMethod.GET, "/internal/v1/bookings/*/confirmed").access(
                            AuthorizationManagers.anyOf(AuthorityAuthorizationManager.hasRole("ADMIN"),
                                    AuthorityAuthorizationManager.hasAuthority("SCOPE_booking:internal")))
                    .requestMatchers(HttpMethod.POST, "/internal/v1/bookings/*/confirm",
                            "/internal/v1/bookings/*/expire").access(
                            AuthorizationManagers.anyOf(AuthorityAuthorizationManager.hasRole("ADMIN"),
                                    internal))
                    .requestMatchers("/api/v1/bookings", "/api/v1/bookings/**").hasRole("CLIENT")
                    // TF-031 — rapports organisateur et administrateur
                    .requestMatchers("/api/v1/reports", "/api/v1/reports/**")
                        .access(AuthorizationManagers.anyOf(
                                AuthorityAuthorizationManager.hasRole("ADMIN"),
                                AuthorityAuthorizationManager.hasRole("ORGANISATEUR")))
                    .anyRequest().denyAll())
                .oauth2ResourceServer(server -> server.jwt(jwt -> jwt.jwtAuthenticationConverter(TicketFlowJwt.converter())))
                .build();
    }
}
