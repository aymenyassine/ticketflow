package com.ticketflow.assistantservice.security;

import com.ticketflow.security.TicketFlowJwt;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * TF-029 — Configuration de sécurité de l'assistant.
 *
 * <p>Toutes les routes /api/v1/assistant/** exigent un JWT valide avec ROLE_CLIENT.
 * Aucun endpoint n'est public — le LLM ne décide jamais de l'autorisation.
 */
@Configuration
@PropertySource("classpath:ticketflow-security.properties")
public class SecurityConfig {

    @Bean
    SecurityFilterChain assistantSecurity(HttpSecurity http) throws Exception {
        return http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(routes -> routes
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/assistant/telegram/webhook").permitAll()
                        .requestMatchers("/api/v1/assistant/**").hasRole("CLIENT")
                        .anyRequest().denyAll())
                .oauth2ResourceServer(server -> server
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(TicketFlowJwt.converter())))
                .build();
    }
}
