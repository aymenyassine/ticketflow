package com.ticketflow.paymentservice.controllers;

import com.ticketflow.paymentservice.dto.PaymentRequest;
import com.ticketflow.paymentservice.dto.PaymentResponse;
import com.ticketflow.paymentservice.entities.PaymentAttempt;
import com.ticketflow.paymentservice.service.PaymentService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {

    private final PaymentService service;

    public PaymentController(PaymentService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PaymentResponse initiate(@AuthenticationPrincipal Jwt jwt,
                                    @Valid @RequestBody PaymentRequest request) {
        try {
            return service.initiate(request, extractCustomerId(jwt));
        } catch (PaymentService.IdempotentPaymentException ex) {
            return PaymentResponse.from(ex.existing);
        }
    }

    @GetMapping("/{id}")
    public PaymentResponse get(@PathVariable UUID id) {
        return service.get(id);
    }

    private Long extractCustomerId(Jwt jwt) {
        Object sub = jwt.getClaim("sub");
        return sub != null ? Long.parseLong(sub.toString()) : null;
    }
}
