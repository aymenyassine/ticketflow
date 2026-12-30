package com.example.booking_service.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * TF-031 — DTO de rapport de capacité par événement.
 * Chaque ligne représente un événement avec son occupation.
 */
public record CapacityReportResponse(
        LocalDate from,
        LocalDate to,
        String scope,
        List<EventCapacityLine> events,
        Instant generatedAt) {

    public record EventCapacityLine(
            java.util.UUID eventId,
            String eventTitle,
            long totalSeats,
            long reservedSeats,
            long availableSeats,
            double occupancyRate) {
    }
}
