package com.ticketflow.security;

import com.ticketflow.security.audit.AuditEntry;
import com.ticketflow.security.audit.AuditService;
import com.ticketflow.security.observability.CorrelationContext;
import com.ticketflow.security.observability.CorrelationFeignInterceptor;
import com.ticketflow.security.observability.CorrelationIdFilter;
import feign.RequestTemplate;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.FilterChain;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CorrelationObservabilityTest {

    @AfterEach
    void cleanupMdc() {
        CorrelationContext.clear();
    }

    @Test
    void filterAcceptsValidCorrelationIdEchoesHeaderAndClearsMdc() throws Exception {
        CorrelationIdFilter filter = new CorrelationIdFilter();
        MockHttpServletRequest request = new MockHttpServletRequest();
        String expected = UUID.randomUUID().toString();
        request.addHeader(CorrelationContext.HEADER, expected);
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicReference<String> insideMdc = new AtomicReference<>();
        FilterChain chain = (req, res) -> insideMdc.set(MDC.get(CorrelationContext.MDC_KEY));

        filter.doFilter(request, response, chain);

        assertThat(insideMdc.get()).isEqualTo(expected);
        assertThat(response.getHeader(CorrelationContext.HEADER)).isEqualTo(expected);
        assertThat(MDC.get(CorrelationContext.MDC_KEY)).isNull();
    }

    @Test
    void filterReplacesCrlfOrOversizedHeaderAndClearsMdcOnFailure() {
        CorrelationIdFilter filter = new CorrelationIdFilter();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(CorrelationContext.HEADER, "bad-id\r\nInjected: true");
        MockHttpServletResponse response = new MockHttpServletResponse();

        FilterChain failingChain = (req, res) -> {
            throw new IllegalStateException("downstream failure");
        };

        assertThatThrownBy(() -> filter.doFilter(request, response, failingChain))
                .isInstanceOf(IllegalStateException.class);

        String echoed = response.getHeader(CorrelationContext.HEADER);
        assertThat(echoed).isNotBlank().doesNotContain("\r", "\n", " ");
        assertThat(UUID.fromString(echoed)).isNotNull();
        assertThat(MDC.get(CorrelationContext.MDC_KEY)).isNull();
    }

    @Test
    void feignInterceptorPropagatesMdcCorrelationIdWithoutOverwritingExplicitHeader() {
        CorrelationFeignInterceptor interceptor = new CorrelationFeignInterceptor();
        String cid = UUID.randomUUID().toString();
        CorrelationContext.set(cid);

        RequestTemplate template = new RequestTemplate();
        interceptor.apply(template);
        assertThat(template.headers().get(CorrelationContext.HEADER)).containsExactly(cid);

        RequestTemplate explicit = new RequestTemplate();
        explicit.header(CorrelationContext.HEADER, "explicit-123");
        interceptor.apply(explicit);
        assertThat(explicit.headers().get(CorrelationContext.HEADER)).containsExactly("explicit-123");
    }

    @Test
    void auditServiceRecordsSanitizedEntryWithoutSecretsOrTokens() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AuditService audit = new AuditService(registry);
        String cid = UUID.randomUUID().toString();
        CorrelationContext.set(cid);

        AuditEntry entry = audit.recordSuccess(
                "admin-1 Bearer eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiIxIn0.sig",
                "CUSTOMER_DELETE",
                "customer:42 webhook_secret=whsec_supersecret iban=FR7612345");

        assertThat(entry.actor()).contains("Bearer [REDACTED]").doesNotContain("eyJhbGciOiJSUzI1NiJ9");
        assertThat(entry.resource()).contains("webhook_secret=[REDACTED]").contains("iban=[REDACTED]")
                .doesNotContain("whsec_supersecret", "FR7612345");
        assertThat(entry.action()).isEqualTo("CUSTOMER_DELETE");
        assertThat(entry.timestamp()).isNotNull();
        assertThat(entry.correlationId()).isEqualTo(cid);
        assertThat(registry.get("ticketflow.audit.events")
                .tag("action", "CUSTOMER_DELETE")
                .tag("outcome", "SUCCESS")
                .counter().count()).isEqualTo(1.0);
    }
}
