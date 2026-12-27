package com.ticketflow.customerservice.security;

import com.ticketflow.security.TicketFlowJwt;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.oauth2.jwt.Jwt;

@Configuration
@PropertySource("classpath:ticketflow-security.properties")
public class SecurityConfig {
    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http,
            @Value("${ticketflow.customer.notification-client-id:notification-service}") String notificationClientId) throws Exception {
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(routes -> routes
                    .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                    .requestMatchers(HttpMethod.GET, "/actuator/metrics", "/actuator/metrics/**").hasRole("ADMIN")
                    .requestMatchers(HttpMethod.POST, "/actuator/refresh").hasRole("ADMIN")
                    .requestMatchers(HttpMethod.GET, "/internal/v1/customers/me", "/internal/v1/customers/me/eligibility").access(
                            AuthorizationManagers.allOf(AuthorityAuthorizationManager.hasRole("CLIENT"),
                                    AuthorityAuthorizationManager.hasAuthority("SCOPE_customer:self")))
                    .requestMatchers(HttpMethod.GET, "/internal/v1/customers/*/notification-recipient").access(
                            AuthorizationManagers.allOf(AuthorityAuthorizationManager.hasAuthority("SCOPE_customer:notify"),
                                    (authentication, context) -> new AuthorizationDecision(
                                            authentication.get().getPrincipal() instanceof Jwt jwt
                                            && notificationClientId.equals(jwt.getClaimAsString("azp")))))
                    .requestMatchers(HttpMethod.DELETE, "/api/v1/customers/me").access(
                            AuthorizationManagers.allOf(AuthorityAuthorizationManager.hasRole("CLIENT"),
                                    AuthorityAuthorizationManager.hasAuthority("SCOPE_customer:self")))
                    .requestMatchers("/api/v1/customers/me", "/api/v1/customers/me/preferences").hasRole("CLIENT")
                    .requestMatchers("/api/v1/customers", "/api/v1/customers/**", "/api/config/message").hasRole("ADMIN")
                    .anyRequest().denyAll())
                .oauth2ResourceServer(server -> server.jwt(jwt -> jwt.jwtAuthenticationConverter(TicketFlowJwt.converter())))
                .build();
    }
}
