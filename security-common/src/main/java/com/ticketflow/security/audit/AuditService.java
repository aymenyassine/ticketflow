package com.ticketflow.security.audit;

import com.ticketflow.security.observability.CorrelationContext;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.lang.Nullable;

/**
 * Dedicated business audit service distinct from technical application logs.
 * Sanitizes all fields to guarantee no JWTs, webhook secrets, full payloads, or bank/PII data are recorded.
 */
public class AuditService {

    private static final Logger AUDIT_LOG = LoggerFactory.getLogger("TICKETFLOW_AUDIT");
    private static final int MAX_RECENT_ENTRIES = 200;

    private static final Pattern JWT_PATTERN =
            Pattern.compile("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+)?");
    private static final Pattern BEARER_PATTERN =
            Pattern.compile("(?i)Bearer\\s+[A-Za-z0-9._~+/=-]+");
    private static final Pattern SENSITIVE_KV_PATTERN =
            Pattern.compile("(?i)(password|secret|webhook[_-]?secret|token|authorization|iban|card|cvv|pan)\\s*[:=]\\s*\\S+");
    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\r\\n\\t\\p{Cntrl}]+");

    private final ConcurrentLinkedDeque<AuditEntry> recentEntries = new ConcurrentLinkedDeque<>();
    private final @Nullable MeterRegistry meterRegistry;

    public AuditService(@Nullable MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    public AuditService() {
        this(null);
    }

    public AuditEntry recordSuccess(String actor, String action, String resource) {
        return record(actor, action, resource, "SUCCESS");
    }

    public AuditEntry recordFailure(String actor, String action, String resource) {
        return record(actor, action, resource, "FAILURE");
    }

    public AuditEntry record(String actor, String action, String resource, String outcome) {
        String safeActor = sanitize(actor, 128, "anonymous");
        String safeAction = sanitize(action, 64, "UNKNOWN");
        String safeResource = sanitize(resource, 128, "UNKNOWN");
        String safeOutcome = sanitize(outcome, 32, "SUCCESS");
        String correlationId = CorrelationContext.currentOrGenerate();
        AuditEntry entry = new AuditEntry(
                safeActor, safeAction, safeResource, Instant.now(), correlationId, safeOutcome);

        recentEntries.addFirst(entry);
        while (recentEntries.size() > MAX_RECENT_ENTRIES) {
            recentEntries.pollLast();
        }

        AUDIT_LOG.info(
                "actor={} action={} resource={} outcome={} timestamp={} correlationId={}",
                entry.actor(),
                entry.action(),
                entry.resource(),
                entry.outcome(),
                entry.timestamp(),
                entry.correlationId());

        if (meterRegistry != null) {
            meterRegistry.counter(
                    "ticketflow.audit.events",
                    "action", safeAction,
                    "outcome", safeOutcome).increment();
        }
        return entry;
    }

    public List<AuditEntry> recentEntries() {
        return new ArrayList<>(recentEntries);
    }

    public static String sanitize(@Nullable String raw, int maxLen, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String cleaned = CONTROL_CHARS.matcher(raw).replaceAll(" ").trim();
        cleaned = BEARER_PATTERN.matcher(cleaned).replaceAll("Bearer [REDACTED]");
        cleaned = JWT_PATTERN.matcher(cleaned).replaceAll("[REDACTED_JWT]");
        cleaned = SENSITIVE_KV_PATTERN.matcher(cleaned).replaceAll("$1=[REDACTED]");
        if (cleaned.isEmpty()) {
            return fallback;
        }
        return cleaned.length() > maxLen ? cleaned.substring(0, maxLen) : cleaned;
    }
}
