package com.example.booking_service.service;

import com.example.booking_service.client.EventAdminFeignClient;
import com.example.booking_service.client.dto.OrganizerEventView;
import com.example.booking_service.dto.CapacityReportResponse;
import com.example.booking_service.dto.CapacityReportResponse.EventCapacityLine;
import com.example.booking_service.dto.SalesReportResponse;
import com.example.booking_service.entities.Booking;
import com.example.booking_service.entities.BookingStatus;
import com.example.booking_service.repos.BookingReportRepo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * TF-031 — Agrégation des rapports de ventes et de capacité.
 *
 * <p>Les données viennent des APIs / projections autorisées,
 * jamais par jointure directe entre bases de services.
 * L'organisateur ne voit que ses événements ; l'admin voit tout.
 */
@Service
@Transactional(readOnly = true)
public class ReportService {

    private static final String CURRENCY = "MAD";

    private final BookingReportRepo reportRepo;
    private final EventAdminFeignClient eventAdminClient;

    public ReportService(BookingReportRepo reportRepo, EventAdminFeignClient eventAdminClient) {
        this.reportRepo = reportRepo;
        this.eventAdminClient = eventAdminClient;
    }

    // =========================================================================
    // RAPPORT DE VENTES
    // =========================================================================

    /**
     * Rapport admin : toutes les réservations sur la période.
     */
    public SalesReportResponse salesReportAdmin(LocalDate from, LocalDate to) {
        validate(from, to);
        Instant start = from.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant end   = to.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();

        List<Booking> bookings = reportRepo.findAllInPeriod(start, end);
        return buildSalesReport(bookings, from, to, "admin:all");
    }

    /**
     * Rapport organisateur : uniquement ses événements.
     * L'authorization bearer est passé à l'event-service pour résoudre les IDs.
     */
    public SalesReportResponse salesReportOrganizer(LocalDate from, LocalDate to, String bearerToken) {
        validate(from, to);
        List<UUID> eventIds = organizerEventIds(bearerToken);
        if (eventIds.isEmpty()) {
            return emptySalesReport(from, to, "organizer");
        }
        Instant start = from.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant end   = to.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();

        List<Booking> bookings = reportRepo.findByEventIdsInPeriod(eventIds, start, end);
        return buildSalesReport(bookings, from, to, "organizer");
    }

    // =========================================================================
    // RAPPORT DE CAPACITÉ
    // =========================================================================

    /**
     * Rapport de capacité admin : tous les événements via event-service,
     * avec repli sur les réservations si event-service est indisponible ou vide.
     */
    public CapacityReportResponse capacityReportAdmin(LocalDate from, LocalDate to, String bearerToken) {
        validate(from, to);
        Instant start = from.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant end   = to.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();

        List<Booking> bookings = reportRepo.findAllInPeriod(start, end);
        List<OrganizerEventView> adminEvents = fetchOrganizerEvents(bearerToken);
        if (adminEvents.isEmpty()) {
            List<UUID> eventIds = bookings.stream()
                    .map(Booking::getEventId).distinct().collect(Collectors.toList());
            return buildCapacityReport(bookings, eventIds, from, to, "admin:all");
        }

        Map<UUID, OrganizerEventView> eventIndex = adminEvents.stream()
                .collect(Collectors.toMap(OrganizerEventView::id, e -> e, (a, b) -> a));

        return buildCapacityReportWithEventData(bookings, eventIndex, from, to, "admin:all");
    }

    /**
     * Rapport de capacité organisateur : uniquement ses événements.
     */
    public CapacityReportResponse capacityReportOrganizer(LocalDate from, LocalDate to, String bearerToken) {
        validate(from, to);
        List<OrganizerEventView> orgEvents = fetchOrganizerEvents(bearerToken);
        if (orgEvents.isEmpty()) {
            return new CapacityReportResponse(from, to, "organizer", List.of(), Instant.now());
        }
        List<UUID> eventIds = orgEvents.stream().map(OrganizerEventView::id).toList();
        Instant start = from.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant end   = to.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();

        List<Booking> bookings = reportRepo.findByEventIdsInPeriod(eventIds, start, end);

        // Construire un index capacité par eventId depuis l'event-service
        Map<UUID, OrganizerEventView> eventIndex = orgEvents.stream()
                .collect(Collectors.toMap(OrganizerEventView::id, e -> e));

        return buildCapacityReportWithEventData(bookings, eventIndex, from, to, "organizer");
    }

    // =========================================================================
    // Helpers privés
    // =========================================================================

    private SalesReportResponse buildSalesReport(
            List<Booking> bookings, LocalDate from, LocalDate to, String scope) {

        long confirmed = bookings.stream().filter(b -> b.getStatus() == BookingStatus.CONFIRMED).count();
        long cancelled = bookings.stream().filter(b -> b.getStatus() == BookingStatus.CANCELLED).count();
        long pending   = bookings.stream().filter(b -> b.getStatus() == BookingStatus.PENDING).count();

        BigDecimal revenue = bookings.stream()
                .filter(b -> b.getStatus() == BookingStatus.CONFIRMED)
                .map(Booking::getTotalPrice)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);

        return new SalesReportResponse(
                from, to, scope,
                bookings.size(), confirmed, cancelled, pending,
                revenue, CURRENCY,
                Instant.now());
    }

    private SalesReportResponse emptySalesReport(LocalDate from, LocalDate to, String scope) {
        return new SalesReportResponse(
                from, to, scope, 0L, 0L, 0L, 0L,
                BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP),
                CURRENCY, Instant.now());
    }

    private CapacityReportResponse buildCapacityReport(
            List<Booking> bookings, List<UUID> eventIds,
            LocalDate from, LocalDate to, String scope) {

        // Regrouper les réservations actives par événement
        Map<UUID, String> titleIndex = bookings.stream()
                .collect(Collectors.toMap(Booking::getEventId, Booking::getEventTitle, (a, b) -> a));

        Map<UUID, Long> reservedByEvent = bookings.stream()
                .filter(b -> b.getStatus() == BookingStatus.CONFIRMED
                        || b.getStatus() == BookingStatus.PENDING)
                .collect(Collectors.groupingBy(Booking::getEventId,
                        Collectors.summingLong(Booking::getQuantity)));

        List<EventCapacityLine> lines = new ArrayList<>();
        for (UUID eventId : eventIds) {
            long reserved = reservedByEvent.getOrDefault(eventId, 0L);
            String title  = titleIndex.getOrDefault(eventId, eventId.toString());
            // Capacité non connue sans appel event-service → on rapporte reserved/reserved
            lines.add(new EventCapacityLine(eventId, title, reserved, reserved, 0L, 100.0));
        }

        return new CapacityReportResponse(from, to, scope, lines, Instant.now());
    }

    private CapacityReportResponse buildCapacityReportWithEventData(
            List<Booking> bookings,
            Map<UUID, OrganizerEventView> eventIndex,
            LocalDate from, LocalDate to, String scope) {

        Map<UUID, Long> reservedByEvent = bookings.stream()
                .filter(b -> b.getStatus() == BookingStatus.CONFIRMED
                        || b.getStatus() == BookingStatus.PENDING)
                .collect(Collectors.groupingBy(Booking::getEventId,
                        Collectors.summingLong(Booking::getQuantity)));

        List<EventCapacityLine> lines = new ArrayList<>();
        for (Map.Entry<UUID, OrganizerEventView> entry : eventIndex.entrySet()) {
            UUID eventId = entry.getKey();
            OrganizerEventView ev = entry.getValue();
            long capacity = ev.capacity();
            long reserved = reservedByEvent.getOrDefault(eventId, 0L);
            long available = Math.max(0, capacity - reserved);
            double rate = capacity > 0
                    ? BigDecimal.valueOf(reserved * 100.0 / capacity)
                            .setScale(2, RoundingMode.HALF_UP).doubleValue()
                    : 0.0;
            lines.add(new EventCapacityLine(eventId, ev.title(), capacity, reserved, available, rate));
        }

        return new CapacityReportResponse(from, to, scope, lines, Instant.now());
    }

    private List<UUID> organizerEventIds(String bearerToken) {
        return fetchOrganizerEvents(bearerToken).stream()
                .map(OrganizerEventView::id).toList();
    }

    private List<OrganizerEventView> fetchOrganizerEvents(String bearerToken) {
        try {
            List<OrganizerEventView> events = eventAdminClient.listMyEvents(bearerToken);
            return events == null ? List.of() : events;
        } catch (Exception e) {
            // Panne event-service → rapport vide avec message de repli
            return List.of();
        }
    }

    private static void validate(LocalDate from, LocalDate to) {
        if (from == null || to == null) {
            throw new IllegalArgumentException("Les dates from et to sont obligatoires");
        }
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("La date from doit être antérieure à to");
        }
        if (from.plusYears(1).isBefore(to)) {
            throw new IllegalArgumentException("La période ne peut pas dépasser 1 an");
        }
    }
}
