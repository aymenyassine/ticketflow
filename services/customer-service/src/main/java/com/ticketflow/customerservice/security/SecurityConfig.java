package com.ticketflow.customerservice.security;

import com.ticketflow.security.TicketFlowJwt;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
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
                    .requestMatchers(HttpMethod.POST, "/actuator/refresh").hasRole("ADMIN")
                    .requestMatchers(HttpMethod.GET, "/internal/v1/customers/me").access(
                            AuthorizationManagers.allOf(AuthorityAuthorizationManager.hasRole("CLIENT"),
                                    AuthorityAuthorizationManager.hasAuthority("SCOPE_customer:self")))
                    .requestMatchers("/api/v1/customers/me").hasRole("CLIENT")
                    .requestMatchers("/api/v1/customers", "/api/v1/customers/**", "/api/config/message").hasRole("ADMIN")
                    .anyRequest().denyAll())
                .oauth2ResourceServer(server -> server.jwt(jwt -> jwt.jwtAuthenticationConverter(TicketFlowJwt.converter())))
                .build();
    }
}
