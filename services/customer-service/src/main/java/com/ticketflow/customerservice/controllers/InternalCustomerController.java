package com.ticketflow.customerservice.controllers;

import com.ticketflow.customerservice.dto.CustomerEligibilityResponse;
import com.ticketflow.customerservice.dto.NotificationRecipientResponse;
import com.ticketflow.customerservice.entities.NotificationPurpose;
import com.ticketflow.customerservice.entities.NotificationChannel;
import com.ticketflow.customerservice.service.CustomerService;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/v1/customers")
public class InternalCustomerController {
    private final CustomerService customers;

    public InternalCustomerController(CustomerService customers) {
        this.customers = customers;
    }

    @GetMapping("/me")
    CustomerIdentity identity(@AuthenticationPrincipal Jwt jwt) {
        return new CustomerIdentity(customers.bySubject(jwt.getSubject()).getId());
    }

    @GetMapping("/me/eligibility")
    CustomerEligibilityResponse eligibility(@AuthenticationPrincipal Jwt jwt) {
        return customers.eligibility(jwt.getSubject());
    }

    @GetMapping("/{id}/notification-recipient")
    NotificationRecipientResponse recipient(@PathVariable @Positive Long id,
            @RequestParam NotificationPurpose purpose,
            @RequestParam(defaultValue = "EMAIL") NotificationChannel channel) {
        return customers.notificationRecipient(id, purpose, channel);
    }

    record CustomerIdentity(Long id) {}
}
