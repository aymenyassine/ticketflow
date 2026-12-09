package com.ticketflow.paymentservice.security;

import com.ticketflow.security.TicketFlowJwt;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@PropertySource("classpath:ticketflow-security.properties")
public class SecurityConfig {

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http) throws Exception {
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(routes -> routes
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .requestMatchers("/api/v1/payments/webhook").permitAll()
                        .requestMatchers("/api/v1/payments", "/api/v1/payments/**").hasRole("CLIENT")
                        .anyRequest().denyAll())
                .oauth2ResourceServer(server -> server.jwt(
                        jwt -> jwt.jwtAuthenticationConverter(TicketFlowJwt.converter())))
                .build();
    }
}
