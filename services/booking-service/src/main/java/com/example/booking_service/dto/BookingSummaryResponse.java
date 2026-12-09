package com.example.booking_service.dto;

import com.example.booking_service.entities.Booking;
import com.example.booking_service.entities.BookingStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record BookingSummaryResponse(
        UUID id,
        Long customerId,
        UUID eventId,
        String eventTitle,
        int quantity,
        BigDecimal totalPrice,
        BookingStatus status,
        Instant createdAt,
        Instant expiresAt,
        String idempotencyKey) {

    public static BookingSummaryResponse from(Booking booking) {
        return new BookingSummaryResponse(
                booking.getId(),
                booking.getCustomerId(),
                booking.getEventId(),
                booking.getEventTitle(),
                booking.getQuantity(),
                booking.getTotalPrice(),
                booking.getStatus(),
                booking.getCreatedAt(),
                booking.getExpiresAt(),
                booking.getIdempotencyKey());
    }
}
