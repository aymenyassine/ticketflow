package com.example.booking_service.controllers;

import com.example.booking_service.client.CustomerFeignClient;
import com.example.booking_service.exceptions.ResourceNotFoundException;
import com.example.booking_service.service.BookingService;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class BookingObligationsController {
    private final BookingService bookings;
    private final CustomerFeignClient customers;

    public BookingObligationsController(BookingService bookings, CustomerFeignClient customers) {
        this.bookings = bookings;
        this.customers = customers;
    }

    @GetMapping("/internal/v1/bookings/customers/{customerId}/obligations")
    Obligations obligations(@PathVariable Long customerId, JwtAuthenticationToken authentication) {
        boolean admin = authentication.getAuthorities().stream()
                .anyMatch(authority -> authority.getAuthority().equals("ROLE_ADMIN"));
        if (!admin && !customerId.equals(
                customers.me("Bearer " + authentication.getToken().getTokenValue()).id())) {
            throw new ResourceNotFoundException("Customer", customerId);
        }
        return new Obligations(bookings.hasActiveObligations(customerId));
    }

    record Obligations(boolean active) {}
}
