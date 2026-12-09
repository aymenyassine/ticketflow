package com.ticketflow.paymentservice.controllers;

import com.ticketflow.paymentservice.client.CustomerIdentityFeignClient;
import com.ticketflow.paymentservice.client.CustomerView;
import com.ticketflow.paymentservice.dto.CreatePaymentAttemptRequest;
import com.ticketflow.paymentservice.dto.PaymentAttemptResponse;
import com.ticketflow.paymentservice.service.PaymentService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping({"/api/v1/payments/attempts", "/api/v1/payments/attempts/"})
public class PaymentController {

    private final PaymentService paymentService;
    private final CustomerIdentityFeignClient customerClient;

    public PaymentController(PaymentService paymentService, CustomerIdentityFeignClient customerClient) {
        this.paymentService = paymentService;
        this.customerClient = customerClient;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PaymentAttemptResponse createAttempt(
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestHeader(value = "X-Correlation-Id", required = false) String correlationIdHeader,
            @Valid @RequestBody CreatePaymentAttemptRequest request) {
        String bearer = "Bearer " + jwt.getTokenValue();
        Long ownerId = resolveOwnerId(bearer);
        return paymentService.createAttempt(
                request,
                ownerId,
                bearer,
                idempotencyKeyHeader,
                parseCorrelationId(correlationIdHeader));
    }

    @GetMapping("/{paymentId}")
    public PaymentAttemptResponse getAttempt(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID paymentId) {
        Long ownerId = resolveOwnerId("Bearer " + jwt.getTokenValue());
        return paymentService.getAttempt(paymentId, ownerId);
    }

    @GetMapping
    public List<PaymentAttemptResponse> listMyAttempts(@AuthenticationPrincipal Jwt jwt) {
        Long ownerId = resolveOwnerId("Bearer " + jwt.getTokenValue());
        return paymentService.listMyAttempts(ownerId);
    }

    private Long resolveOwnerId(String bearer) {
        CustomerView customer = customerClient.me(bearer);
        if (customer == null || customer.id() == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Customer identity is unavailable");
        }
        return customer.id();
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
