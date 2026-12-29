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
        String idempotencyKey,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        java.util.List<Line> lines) {

    public record Line(UUID id, UUID eventId, int quantity, String tierLabel) {
        public Line(UUID id, UUID eventId, int quantity) {
            this(id, eventId, quantity, null);
        }
    }

    public static BookingSummaryResponse confirmed(Booking booking) {
        return from(booking, booking.getLines().stream()
                .map(line -> new Line(line.getId(), line.getEventId(), line.getQuantity(), line.getTierLabel())).toList());
    }

    public static BookingSummaryResponse from(Booking booking) {
        return from(booking, null);
    }

    private static BookingSummaryResponse from(Booking booking, java.util.List<Line> lines) {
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
                booking.getIdempotencyKey(), lines);
    }
}
