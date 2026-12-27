package com.ticketflow.paymentservice.controllers;

import com.ticketflow.paymentservice.dto.RefundRequest;
import com.ticketflow.paymentservice.dto.RefundResponse;
import com.ticketflow.paymentservice.service.PaymentService;
import com.ticketflow.security.audit.AuditService;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/v1/payments")
public class PaymentInternalController {

    private final PaymentService paymentService;
    private final AuditService audit;

    public PaymentInternalController(PaymentService paymentService) {
        this(paymentService, new AuditService());
    }

    @Autowired
    public PaymentInternalController(PaymentService paymentService, ObjectProvider<AuditService> auditProvider) {
        this(paymentService, auditProvider.getIfAvailable(AuditService::new));
    }

    PaymentInternalController(PaymentService paymentService, AuditService audit) {
        this.paymentService = paymentService;
        this.audit = audit;
    }

    @PostMapping("/{paymentId}/refund")
    public RefundResponse refund(
            @PathVariable UUID paymentId,
            @RequestHeader(value = "Idempotency-Key", required = false) String headerKey,
            @RequestHeader(value = "X-Correlation-Id", required = false) String correlationIdHeader,
            @RequestBody(required = false) RefundRequest request) {
        String reason = request != null ? request.reason() : null;
        String effectiveKey = (request != null && request.idempotencyKey() != null && !request.idempotencyKey().isBlank())
                ? request.idempotencyKey()
                : headerKey;
        RefundResponse response = paymentService.compensateRefund(
                paymentId,
                reason,
                effectiveKey,
                parseCorrelationId(correlationIdHeader));
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        audit.recordSuccess(auth != null ? auth.getName() : "internal", "PAYMENT_REFUND", "payment:" + paymentId);
        return response;
    }

    private static UUID parseCorrelationId(String header) {
        if (header == null || header.isBlank()) {
            return UUID.randomUUID();
        }
        try {
            return UUID.fromString(header.trim());
        } catch (IllegalArgumentException ex) {
            return UUID.randomUUID();
        }
    }
}
