package com.example.booking_service.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * TF-031 — DTO de rapport de ventes.
 * Indique la fraîcheur (generatedAt) et le périmètre (from/to, scope).
 */
public record SalesReportResponse(
        LocalDate from,
        LocalDate to,
        String scope,           // "organizer:{subject}" ou "admin:all"
        long totalBookings,
        long confirmedBookings,
        long cancelledBookings,
        long pendingBookings,
        BigDecimal totalRevenue,
        String currency,
        Instant generatedAt) {
}
