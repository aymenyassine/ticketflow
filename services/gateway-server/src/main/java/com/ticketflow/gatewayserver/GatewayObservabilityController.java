package com.ticketflow.gatewayserver;

import com.ticketflow.security.audit.AuditEntry;
import com.ticketflow.security.audit.AuditService;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.micrometer.metrics.actuate.endpoint.MetricsEndpoint;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Operator health and audit summary endpoints (ADMIN role only).
 * Exposes service availability, metric names, and sanitized audit entries without secrets or private topology.
 */
@RestController
@RequestMapping("/api/v1/admin")
public class GatewayObservabilityController {

    private final ObjectProvider<HealthEndpoint> healthEndpointProvider;
    private final ObjectProvider<MetricsEndpoint> metricsEndpointProvider;
    private final ObjectProvider<DiscoveryClient> discoveryClientProvider;
    private final AuditService auditService;

    public GatewayObservabilityController(
            ObjectProvider<HealthEndpoint> healthEndpointProvider,
            ObjectProvider<MetricsEndpoint> metricsEndpointProvider,
            ObjectProvider<DiscoveryClient> discoveryClientProvider,
            AuditService auditService) {
        this.healthEndpointProvider = healthEndpointProvider;
        this.metricsEndpointProvider = metricsEndpointProvider;
        this.discoveryClientProvider = discoveryClientProvider;
        this.auditService = auditService;
    }

    @GetMapping("/health-dashboard")
    public Map<String, Object> healthDashboard(@AuthenticationPrincipal Jwt jwt) {
        String actor = jwt != null ? jwt.getSubject() : "admin";
        auditService.recordSuccess(actor, "VIEW_HEALTH_DASHBOARD", "gateway:/api/v1/admin/health-dashboard");

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("timestamp", Instant.now());

        HealthEndpoint health = healthEndpointProvider.getIfAvailable();
        summary.put("gatewayStatus", health != null ? health.health().getStatus().getCode() : "UNKNOWN");

        DiscoveryClient discovery = discoveryClientProvider.getIfAvailable();
        if (discovery != null) {
            Map<String, Integer> services = new LinkedHashMap<>();
            for (String serviceId : discovery.getServices()) {
                services.put(serviceId, discovery.getInstances(serviceId).size());
            }
            summary.put("registeredServices", services);
        }

        MetricsEndpoint metrics = metricsEndpointProvider.getIfAvailable();
        if (metrics != null) {
            var names = metrics.listNames().getNames().stream()
                    .filter(name -> name.startsWith("ticketflow.")
                            || name.startsWith("resilience4j.")
                            || name.equals("http.server.requests"))
                    .sorted()
                    .toList();
            summary.put("availableTelemetryMetrics", names);
        }
        return summary;
    }

    @GetMapping("/audit")
    public List<AuditEntry> recentAudit(@AuthenticationPrincipal Jwt jwt) {
        String actor = jwt != null ? jwt.getSubject() : "admin";
        auditService.recordSuccess(actor, "VIEW_AUDIT_LOG", "gateway:/api/v1/admin/audit");
        return auditService.recentEntries();
    }
}
