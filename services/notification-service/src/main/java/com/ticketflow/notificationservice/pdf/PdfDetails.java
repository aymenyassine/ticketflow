package com.ticketflow.notificationservice.pdf;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Enriched event, seat, quantity, tier (e.g. VIP/Standard), and price details rendered into TicketFlow PDFs.
 */
public record PdfDetails(
        UUID bookingId,
        UUID ticketId,
        UUID eventId,
        String eventTitle,
        String venue,
        String city,
        Instant startsAt,
        Integer seatNo,
        Integer quantity,
        String tierLabel,
        BigDecimal totalPrice,
        String currency) {

    public static PdfDetails empty() {
        return new PdfDetails(null, null, null, null, null, null, null, null, null, null, null, null);
    }

    public PdfDetails mergeWith(PdfDetails fallback) {
        if (fallback == null) {
            return this;
        }
        return new PdfDetails(
                bookingId != null ? bookingId : fallback.bookingId,
                ticketId != null ? ticketId : fallback.ticketId,
                eventId != null ? eventId : fallback.eventId,
                nonBlank(eventTitle) ? eventTitle : fallback.eventTitle,
                nonBlank(venue) ? venue : fallback.venue,
                nonBlank(city) ? city : fallback.city,
                startsAt != null ? startsAt : fallback.startsAt,
                seatNo != null ? seatNo : fallback.seatNo,
                quantity != null ? quantity : fallback.quantity,
                nonBlank(tierLabel) ? tierLabel : fallback.tierLabel,
                totalPrice != null ? totalPrice : fallback.totalPrice,
                nonBlank(currency) ? currency : fallback.currency
        );
    }

    private static boolean nonBlank(String s) {
        return s != null && !s.isBlank();
    }
}
