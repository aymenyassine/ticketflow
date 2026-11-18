package com.example.booking_service.controllers;

import com.example.booking_service.dto.BookingRequest;
import com.example.booking_service.dto.BookingResponse;
import com.example.booking_service.service.BookingService;
import jakarta.validation.Valid;
import com.example.booking_service.client.CustomerFeignClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping({"/api/v1/bookings", "/api/v1/bookings/"})
public class BookingController {
    private final BookingService service;

    private final CustomerFeignClient customers;

    public BookingController(BookingService service, CustomerFeignClient customers) {
        this.customers = customers;
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public BookingResponse create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody BookingRequest request) {
        return service.create(request, customerId(jwt));
    }

    @GetMapping("/{id}")
    public BookingResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return service.get(id, customerId(jwt));
    }

    @GetMapping("/customer/{customerId}")
    public List<BookingResponse> getByCustomer(@AuthenticationPrincipal Jwt jwt, @PathVariable Long customerId) {
        return service.getByCustomer(customerId, customerId(jwt));
    }

    @PostMapping("/{id}/cancel")
    public BookingResponse cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return service.cancel(id, customerId(jwt));
    }
    // Delegate this bearer only to the customer identity endpoint.
    private Long customerId(Jwt jwt) {
        return customers.me("Bearer " + jwt.getTokenValue()).id();
    }
}
