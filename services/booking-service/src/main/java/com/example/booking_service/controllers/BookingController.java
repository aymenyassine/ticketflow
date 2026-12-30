package com.example.booking_service.controllers;

import com.example.booking_service.client.CustomerFeignClient;
import com.example.booking_service.dto.BookingHoldResponse;
import com.example.booking_service.dto.BookingResponse;
import com.example.booking_service.dto.CancelBookingRequest;
import com.example.booking_service.dto.CreateBookingRequest;
import com.example.booking_service.exceptions.BusinessRuleException;
import com.example.booking_service.service.BookingService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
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
    public BookingResponse create(@AuthenticationPrincipal Jwt jwt,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @Valid @RequestBody CreateBookingRequest request) {
        var eligibility = customers.eligibility("Bearer " + jwt.getTokenValue());
        if (eligibility == null || eligibility.customerId() == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Customer eligibility is unavailable");
        }
        if (!eligibility.active() || !eligibility.bookingAllowed()) {
            throw new BusinessRuleException("Customer account is not eligible for booking");
        }
        String key = (request.idempotencyKey() != null && !request.idempotencyKey().isBlank())
                ? request.idempotencyKey()
                : idempotencyKeyHeader;
        CreateBookingRequest effective = new CreateBookingRequest(
                request.customerId(), request.eventId(), request.tierId(),
                request.quantity(), key, request.lines());
        try {
            return service.create(effective, eligibility.customerId(), true);
        } catch (DataIntegrityViolationException ex) {
            if (key != null && !key.isBlank()) {
                return service.findByIdempotencyKey(key, eligibility.customerId())
                        .orElseThrow(() -> ex);
            }
            throw ex;
        }
    }

    @GetMapping("/me")
    public List<BookingResponse> getMine(@AuthenticationPrincipal Jwt jwt) {
        Long id = customerId(jwt);
        return service.getByCustomer(id, id);
    }

    @GetMapping("/{id}")
    public BookingResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return service.get(id, customerId(jwt));
    }

    @GetMapping("/{id}/hold")
    public BookingHoldResponse getHold(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return service.getHold(id, customerId(jwt));
    }

    @GetMapping("/customer/{customerId}")
    public List<BookingResponse> getByCustomer(@AuthenticationPrincipal Jwt jwt, @PathVariable Long customerId) {
        return service.getByCustomer(customerId, customerId(jwt));
    }

    @PostMapping("/{id}/cancel")
    public BookingResponse cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestBody(required = false) CancelBookingRequest request) {
        return service.cancel(id, customerId(jwt), request == null ? null : request.ticketIds());
    }

    // Identity still resolves after closure so existing bookings remain accessible.
    private Long customerId(Jwt jwt) {
        return customers.me("Bearer " + jwt.getTokenValue()).id();
    }
}
