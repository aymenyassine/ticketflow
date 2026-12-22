package com.example.booking_service.controllers;

import com.example.booking_service.dto.BookingSummaryResponse;
import com.example.booking_service.service.BookingService;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/internal/v1/bookings")
public class BookingInternalController {

    private final BookingService service;

    public BookingInternalController(BookingService service) {
        this.service = service;
    }

    @GetMapping("/{id}/confirmed")
    public BookingSummaryResponse getConfirmed(@PathVariable UUID id) {
        return service.getConfirmed(id);
    }

    @GetMapping("/{id}/payable")
    public BookingSummaryResponse getPayable(@PathVariable UUID id) {
        return service.getPayable(id);
    }

    @PostMapping("/{id}/confirm")
    public BookingSummaryResponse confirm(@PathVariable UUID id,
            @RequestParam(required = false) UUID paymentId) {
        return service.confirm(id, paymentId);
    }

    @PostMapping("/{id}/expire")
    public BookingSummaryResponse expire(@PathVariable UUID id) {
        return service.expire(id);
    }
}
