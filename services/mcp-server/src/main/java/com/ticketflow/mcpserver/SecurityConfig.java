package com.ticketflow.mcpserver;

import com.ticketflow.security.TicketFlowJwt;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Stateless resource server security configuration for the MCP Tool Server.
 * Public tools are reachable anonymously, while personal tools enforce delegated
 * JWT identity, ROLE_CLIENT, and explicit scope in ToolAuthorizationService.
 */
@Configuration
@PropertySource("classpath:ticketflow-security.properties")
public class SecurityConfig {

    @Bean
    SecurityFilterChain mcpSecurityFilterChain(HttpSecurity http) throws Exception {
        return http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(routes -> routes
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/metrics", "/actuator/metrics/**",
                                "/actuator/circuitbreakers", "/actuator/circuitbreakers/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/mcp/tools").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/mcp/tools/*", "/mcp").permitAll()
                        .anyRequest().denyAll())
                .oauth2ResourceServer(server -> server
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(TicketFlowJwt.converter())))
                .build();
    }
}
