package com.example.booking_service.dto;

import com.example.booking_service.entities.Booking;
import com.example.booking_service.entities.BookingLine;
import com.example.booking_service.entities.BookingStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record BookingResponse(UUID id, Long customerId, UUID eventId, String eventTitle, int quantity,
        BigDecimal unitPrice, BigDecimal totalPrice, BookingStatus status, Instant createdAt,
        String idempotencyKey, Instant expiresAt, List<LineResponse> lines) {

    public static BookingResponse from(Booking booking) {
        List<LineResponse> lineResponses = booking.getLines() == null
                ? List.of()
                : booking.getLines().stream().map(LineResponse::from).toList();
        return new BookingResponse(booking.getId(), booking.getCustomerId(), booking.getEventId(),
                booking.getEventTitle(), booking.getQuantity(), booking.getUnitPrice(),
                booking.getTotalPrice(), booking.effectiveStatus(Instant.now()), booking.getCreatedAt(),
                booking.getIdempotencyKey(), booking.getExpiresAt(), lineResponses);
    }

    public record LineResponse(UUID id, UUID eventId, UUID tierId, UUID inventoryHoldId,
            int quantity, BigDecimal unitPrice, String eventTitle, String tierLabel) {
        public static LineResponse from(BookingLine line) {
            return new LineResponse(line.getId(), line.getEventId(), line.getTierId(),
                    line.getInventoryHoldId(), line.getQuantity(), line.getUnitPrice(),
                    line.getEventTitle(), line.getTierLabel());
        }
    }
}
