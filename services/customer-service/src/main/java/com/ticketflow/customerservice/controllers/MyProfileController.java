package com.ticketflow.customerservice.controllers;

import com.ticketflow.customerservice.dto.CustomerRequest;
import com.ticketflow.customerservice.dto.CustomerResponse;
import com.ticketflow.customerservice.service.CustomerService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
public class MyProfileController {
    private final CustomerService customers;

    public MyProfileController(CustomerService customers) {
        this.customers = customers;
    }

    @PostMapping("/api/v1/customers/me")
    @ResponseStatus(HttpStatus.CREATED)
    CustomerResponse create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CustomerRequest request) {
        return CustomerResponse.from(customers.create(request, jwt.getSubject()));
    }

    @GetMapping("/api/v1/customers/me")
    CustomerResponse me(@AuthenticationPrincipal Jwt jwt) {
        return CustomerResponse.from(customers.bySubject(jwt.getSubject()));
    }

    @PutMapping("/api/v1/customers/me")
    CustomerResponse update(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CustomerRequest request) {
        return CustomerResponse.from(customers.update(customers.bySubject(jwt.getSubject()).getId(), request));
    }

    @GetMapping("/internal/v1/customers/me")
    CustomerIdentity identity(@AuthenticationPrincipal Jwt jwt) {
        return new CustomerIdentity(customers.bySubject(jwt.getSubject()).getId());
    }

    record CustomerIdentity(Long id) {}
}
