package com.example.booking_service.controllers;

import com.example.booking_service.dto.BookingSummaryResponse;
import com.example.booking_service.entities.BookingStatus;
import com.example.booking_service.exceptions.ResourceNotFoundException;
import com.example.booking_service.repos.BookingRepo;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/internal/v1/bookings")
public class BookingInternalController {

    private final BookingRepo bookings;

    public BookingInternalController(BookingRepo bookings) {
        this.bookings = bookings;
    }

    @GetMapping("/{id}/confirmed")
    public BookingSummaryResponse getConfirmed(@PathVariable UUID id) {
        return bookings.findById(id)
                .filter(b -> b.getStatus() == BookingStatus.CONFIRMED)
                .map(BookingSummaryResponse::from)
                .orElseThrow(() -> new ResourceNotFoundException("Confirmed booking", id));
    }

    @GetMapping("/{id}/payable")
    public BookingSummaryResponse getPayable(@PathVariable UUID id) {
        return bookings.findById(id)
                .filter(b -> b.getStatus() == BookingStatus.PENDING)
                .map(BookingSummaryResponse::from)
                .orElseThrow(() -> new ResourceNotFoundException("Payable booking", id));
    }
}
