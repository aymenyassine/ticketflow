package com.ticketflow.customerservice.controllers;

import com.ticketflow.customerservice.dto.CustomerRequest;
import com.ticketflow.customerservice.dto.CustomerResponse;
import com.ticketflow.customerservice.dto.CustomerPreferencesRequest;
import com.ticketflow.customerservice.dto.CustomerPreferencesResponse;
import com.ticketflow.customerservice.dto.CustomerPreferencesPatch;
import com.ticketflow.customerservice.dto.CustomerProfilePatch;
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
        return CustomerResponse.from(customers.updateBySubject(jwt.getSubject(), request));
    }

    @PatchMapping("/api/v1/customers/me")
    CustomerResponse patch(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CustomerProfilePatch request) {
        return CustomerResponse.from(customers.patchBySubject(jwt.getSubject(), request));
    }

    @GetMapping("/api/v1/customers/me/preferences")
    CustomerPreferencesResponse preferences(@AuthenticationPrincipal Jwt jwt) {
        return customers.preferences(jwt.getSubject());
    }

    @PutMapping("/api/v1/customers/me/preferences")
    CustomerPreferencesResponse preferences(@AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CustomerPreferencesRequest request) {
        return customers.updatePreferences(jwt.getSubject(), request);
    }

    @PatchMapping("/api/v1/customers/me/preferences")
    CustomerPreferencesResponse patchPreferences(@AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CustomerPreferencesPatch request) {
        return customers.patchPreferences(jwt.getSubject(), request);
    }

    @DeleteMapping("/api/v1/customers/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void close(@AuthenticationPrincipal Jwt jwt) {
        customers.closeBySubject(jwt.getSubject(), jwt.getTokenValue());
    }
}
