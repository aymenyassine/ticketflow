package com.example.booking_service;

import com.example.booking_service.client.EventAdminFeignClient;
import com.example.booking_service.client.dto.OrganizerEventView;
import com.example.booking_service.dto.CapacityReportResponse;
import com.example.booking_service.dto.SalesReportResponse;
import com.example.booking_service.entities.Booking;
import com.example.booking_service.entities.BookingStatus;
import com.example.booking_service.repos.BookingReportRepo;
import com.example.booking_service.service.ReportService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * TF-031 — Tests unitaires de ReportService.
 * Vérifie : agrégation admin/organisateur, période invalide,
 * aucune vente, scope et generatedAt présents.
 */
@ExtendWith(MockitoExtension.class)
class ReportServiceTest {

    @Mock BookingReportRepo reportRepo;
    @Mock EventAdminFeignClient eventAdminClient;

    private ReportService service;

    private static final LocalDate FROM = LocalDate.of(2026, 1, 1);
    private static final LocalDate TO   = LocalDate.of(2026, 6, 30);

    @BeforeEach
    void setUp() {
        service = new ReportService(reportRepo, eventAdminClient);
    }

    // =========================================================================
    // 1. Rapport ventes ADMIN
    // =========================================================================

    @Test
    void adminSalesReportAggregatesAllBookingsInPeriod() {
        UUID eventId = UUID.randomUUID();
        List<Booking> bookings = List.of(
                booking(eventId, BookingStatus.CONFIRMED, new BigDecimal("150.00")),
                booking(eventId, BookingStatus.CONFIRMED, new BigDecimal("400.00")),
                booking(eventId, BookingStatus.CANCELLED, new BigDecimal("150.00")),
                booking(eventId, BookingStatus.PENDING,   new BigDecimal("150.00"))
        );
        when(reportRepo.findAllInPeriod(any(), any())).thenReturn(bookings);

        SalesReportResponse report = service.salesReportAdmin(FROM, TO);

        assertThat(report.totalBookings()).isEqualTo(4);
        assertThat(report.confirmedBookings()).isEqualTo(2);
        assertThat(report.cancelledBookings()).isEqualTo(1);
        assertThat(report.pendingBookings()).isEqualTo(1);
        assertThat(report.totalRevenue()).isEqualByComparingTo(new BigDecimal("550.00"));
        assertThat(report.scope()).isEqualTo("admin:all");
        assertThat(report.generatedAt()).isNotNull();
        assertThat(report.currency()).isEqualTo("MAD");
    }

    // =========================================================================
    // 2. Rapport ventes ORGANISATEUR — filtre par événements
    // =========================================================================

    @Test
    void organizerSalesReportFiltersToOwnEvents() {
        UUID eventId = UUID.randomUUID();
        when(eventAdminClient.listMyEvents(anyString()))
                .thenReturn(List.of(new OrganizerEventView(
                        eventId, "Mon Concert", "PUBLISHED", 500,
                        new BigDecimal("150.00"), Instant.now().plusSeconds(3600))));

        List<Booking> bookings = List.of(
                booking(eventId, BookingStatus.CONFIRMED, new BigDecimal("150.00"))
        );
        when(reportRepo.findByEventIdsInPeriod(any(), any(), any())).thenReturn(bookings);

        SalesReportResponse report = service.salesReportOrganizer(FROM, TO, "Bearer token");

        assertThat(report.totalBookings()).isEqualTo(1);
        assertThat(report.confirmedBookings()).isEqualTo(1);
        assertThat(report.scope()).isEqualTo("organizer");
        verify(eventAdminClient).listMyEvents("Bearer token");
    }

    // =========================================================================
    // 3. Organisateur sans événements → rapport vide
    // =========================================================================

    @Test
    void organizerWithNoEventsReturnsEmptyReport() {
        when(eventAdminClient.listMyEvents(anyString())).thenReturn(List.of());

        SalesReportResponse report = service.salesReportOrganizer(FROM, TO, "Bearer token");

        assertThat(report.totalBookings()).isZero();
        assertThat(report.totalRevenue()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(report.generatedAt()).isNotNull();
    }

    // =========================================================================
    // 4. Période invalide → IllegalArgumentException
    // =========================================================================

    @Test
    void invalidPeriodThrowsIllegalArgument() {
        assertThatThrownBy(() -> service.salesReportAdmin(TO, FROM))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("from");
    }

    @Test
    void periodExceedingOneYearIsRejected() {
        assertThatThrownBy(() -> service.salesReportAdmin(
                LocalDate.of(2025, 1, 1), LocalDate.of(2026, 6, 1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("1 an");
    }

    // =========================================================================
    // 5. Rapport capacité ORGANISATEUR — taux d'occupation calculé
    // =========================================================================

    @Test
    void organizerCapacityReportComputesOccupancyRate() {
        UUID eventId = UUID.randomUUID();
        when(eventAdminClient.listMyEvents(anyString()))
                .thenReturn(List.of(new OrganizerEventView(
                        eventId, "Gala", "PUBLISHED", 100,
                        new BigDecimal("80.00"), Instant.now().plusSeconds(3600))));

        // 40 places réservées sur 100
        Booking b = booking(eventId, BookingStatus.CONFIRMED, new BigDecimal("80.00"));
        ReflectionTestUtils.setField(b, "quantity", 40);
        when(reportRepo.findByEventIdsInPeriod(any(), any(), any())).thenReturn(List.of(b));

        CapacityReportResponse report = service.capacityReportOrganizer(FROM, TO, "Bearer token");

        assertThat(report.events()).hasSize(1);
        CapacityReportResponse.EventCapacityLine line = report.events().get(0);
        assertThat(line.totalSeats()).isEqualTo(100);
        assertThat(line.reservedSeats()).isEqualTo(40);
        assertThat(line.availableSeats()).isEqualTo(60);
        assertThat(line.occupancyRate()).isEqualTo(40.0);
        assertThat(report.generatedAt()).isNotNull();
    }

    // =========================================================================
    // 6. Event-service indisponible → rapport vide sans exception
    // =========================================================================

    @Test
    void eventServiceFailureReturnsFallbackEmptyReport() {
        when(eventAdminClient.listMyEvents(anyString()))
                .thenThrow(new RuntimeException("event-service unreachable"));

        SalesReportResponse report = service.salesReportOrganizer(FROM, TO, "Bearer token");

        assertThat(report.totalBookings()).isZero();
        assertThat(report.generatedAt()).isNotNull();
    }

    // =========================================================================
    // 7. Rapport capacité ADMIN — données event-service et repli gracieux
    // =========================================================================

    @Test
    void adminCapacityReportUsesEventServiceCapacities() {
        UUID eventId = UUID.randomUUID();
        when(eventAdminClient.listMyEvents("Bearer admin-token"))
                .thenReturn(List.of(new OrganizerEventView(
                        eventId, "Festival", "PUBLISHED", 200,
                        new BigDecimal("120.00"), Instant.now().plusSeconds(3600))));

        Booking confirmed = booking(eventId, BookingStatus.CONFIRMED, new BigDecimal("120.00"));
        ReflectionTestUtils.setField(confirmed, "quantity", 50);
        Booking pending = booking(eventId, BookingStatus.PENDING, new BigDecimal("120.00"));
        ReflectionTestUtils.setField(pending, "quantity", 10);
        Booking cancelled = booking(eventId, BookingStatus.CANCELLED, new BigDecimal("120.00"));
        ReflectionTestUtils.setField(cancelled, "quantity", 20);
        when(reportRepo.findAllInPeriod(any(), any())).thenReturn(List.of(confirmed, pending, cancelled));

        CapacityReportResponse report = service.capacityReportAdmin(FROM, TO, "Bearer admin-token");

        assertThat(report.scope()).isEqualTo("admin:all");
        assertThat(report.events()).hasSize(1);
        CapacityReportResponse.EventCapacityLine line = report.events().get(0);
        assertThat(line.eventId()).isEqualTo(eventId);
        assertThat(line.eventTitle()).isEqualTo("Festival");
        assertThat(line.totalSeats()).isEqualTo(200);
        assertThat(line.reservedSeats()).isEqualTo(60);
        assertThat(line.availableSeats()).isEqualTo(140);
        assertThat(line.occupancyRate()).isEqualTo(30.0);
        assertThat(report.generatedAt()).isNotNull();
        verify(eventAdminClient).listMyEvents("Bearer admin-token");
    }

    @Test
    void adminCapacityReportFallsBackWhenEventServiceFails() {
        UUID eventId = UUID.randomUUID();
        when(eventAdminClient.listMyEvents(anyString()))
                .thenThrow(new RuntimeException("event-service unreachable"));

        Booking confirmed = booking(eventId, BookingStatus.CONFIRMED, new BigDecimal("100.00"));
        ReflectionTestUtils.setField(confirmed, "quantity", 25);
        when(reportRepo.findAllInPeriod(any(), any())).thenReturn(List.of(confirmed));

        CapacityReportResponse report = service.capacityReportAdmin(FROM, TO, "Bearer admin-token");

        assertThat(report.scope()).isEqualTo("admin:all");
        assertThat(report.events()).hasSize(1);
        CapacityReportResponse.EventCapacityLine line = report.events().get(0);
        assertThat(line.eventId()).isEqualTo(eventId);
        assertThat(line.totalSeats()).isEqualTo(25);
        assertThat(line.reservedSeats()).isEqualTo(25);
        assertThat(line.availableSeats()).isZero();
        assertThat(line.occupancyRate()).isEqualTo(100.0);
    }

    @Test
    void adminCapacityReportFallsBackWhenEventServiceReturnsEmpty() {
        UUID eventId = UUID.randomUUID();
        when(eventAdminClient.listMyEvents(anyString())).thenReturn(List.of());

        Booking confirmed = booking(eventId, BookingStatus.CONFIRMED, new BigDecimal("100.00"));
        ReflectionTestUtils.setField(confirmed, "quantity", 15);
        when(reportRepo.findAllInPeriod(any(), any())).thenReturn(List.of(confirmed));

        CapacityReportResponse report = service.capacityReportAdmin(FROM, TO, "Bearer admin-token");

        assertThat(report.scope()).isEqualTo("admin:all");
        assertThat(report.events()).hasSize(1);
        CapacityReportResponse.EventCapacityLine line = report.events().get(0);
        assertThat(line.eventId()).isEqualTo(eventId);
        assertThat(line.totalSeats()).isEqualTo(15);
        assertThat(line.reservedSeats()).isEqualTo(15);
        assertThat(line.availableSeats()).isZero();
        assertThat(line.occupancyRate()).isEqualTo(100.0);
    }

    // =========================================================================
    // Helper
    // =========================================================================

    private Booking booking(UUID eventId, BookingStatus status, BigDecimal price) {
        Booking b = new Booking(1L, eventId, "Concert", 1, price);
        if (status == BookingStatus.CONFIRMED) b.confirm();
        else if (status == BookingStatus.CANCELLED) b.cancel();
        else if (status == BookingStatus.EXPIRED) b.expire();
        return b;
    }
}
