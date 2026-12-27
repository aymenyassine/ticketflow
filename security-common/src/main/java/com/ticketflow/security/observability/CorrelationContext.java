package com.ticketflow.security.observability;

import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;

/**
 * Shared correlation ID utilities for MDC propagation and strict header sanitization.
 */
public final class CorrelationContext {
    public static final String HEADER = "X-Correlation-ID";
    public static final String MDC_KEY = "correlationId";
    public static final int MAX_LENGTH = 64;

    private static final Pattern VALID_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");

    private CorrelationContext() {}

    public static String resolveOrGenerate(String raw) {
        if (raw == null) {
            return UUID.randomUUID().toString();
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_LENGTH || !VALID_PATTERN.matcher(trimmed).matches()) {
            return UUID.randomUUID().toString();
        }
        return trimmed;
    }

    public static String currentOrGenerate() {
        return resolveOrGenerate(MDC.get(MDC_KEY));
    }

    public static String currentIfPresent() {
        String value = MDC.get(MDC_KEY);
        if (value == null || value.isBlank() || !VALID_PATTERN.matcher(value).matches()) {
            return null;
        }
        return value;
    }

    public static void set(String correlationId) {
        MDC.put(MDC_KEY, resolveOrGenerate(correlationId));
    }

    public static void clear() {
        MDC.remove(MDC_KEY);
    }
}
