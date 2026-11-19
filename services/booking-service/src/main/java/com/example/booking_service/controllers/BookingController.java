package com.example.booking_service.controllers;

import com.example.booking_service.dto.BookingRequest;
import com.example.booking_service.dto.BookingResponse;
import com.example.booking_service.service.BookingService;
import com.example.booking_service.exceptions.BusinessRuleException;
import jakarta.validation.Valid;
import com.example.booking_service.client.CustomerFeignClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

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
        var eligibility = customers.eligibility("Bearer " + jwt.getTokenValue());
        if (eligibility == null || eligibility.customerId() == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Customer eligibility is unavailable");
        }
        if (!eligibility.active() || !eligibility.bookingAllowed()) {
            throw new BusinessRuleException("Customer account is not eligible for booking");
        }
        return service.create(request, eligibility.customerId());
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
    // Identity still resolves after closure so existing bookings remain accessible.
    private Long customerId(Jwt jwt) {
        return customers.me("Bearer " + jwt.getTokenValue()).id();
    }
}
