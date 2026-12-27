package com.ticketflow.security.observability;

import feign.RequestInterceptor;
import feign.RequestTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Propagates X-Correlation-ID from SLF4J MDC (or current servlet request) to outgoing OpenFeign calls.
 */
public class CorrelationFeignInterceptor implements RequestInterceptor {

    @Override
    public void apply(RequestTemplate template) {
        if (hasHeaderIgnoreCase(template, CorrelationContext.HEADER)) {
            return;
        }
        String correlationId = CorrelationContext.currentIfPresent();
        if (correlationId == null && RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            correlationId = CorrelationContext.resolveOrGenerate(
                    attrs.getRequest().getHeader(CorrelationContext.HEADER));
        } else {
            correlationId = CorrelationContext.resolveOrGenerate(correlationId);
        }
        template.header(CorrelationContext.HEADER, correlationId);
    }

    private static boolean hasHeaderIgnoreCase(RequestTemplate template, String name) {
        for (String key : template.headers().keySet()) {
            if (name.equalsIgnoreCase(key) && !template.headers().get(key).isEmpty()) {
                return true;
            }
        }
        return false;
    }
}
