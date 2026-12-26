package com.example.booking_service.service;

import com.example.booking_service.entities.HoldReference;
import com.example.booking_service.entities.HoldState;
import com.example.booking_service.repos.BookingRepo;
import com.example.booking_service.repos.HoldReferenceRepo;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Resumes paid confirmations first, then expires unpaid bookings, resumes pending releases and purges
 * settled references without booking. Safe on several instances.
 */
@Component
@ConditionalOnProperty(name = "ticketflow.booking.inventory-job.enabled", havingValue = "true", matchIfMissing = true)
public class BookingInventoryJob {
    private static final Logger log = LoggerFactory.getLogger(BookingInventoryJob.class);
    private static final int BATCH = 50;
    private static final int EXPIRY_PAGES = 10;
    private static final Cursor START = new Cursor(Instant.EPOCH, new UUID(0, 0));
    private static final int PURGE_BATCH = 500;

    private final BookingRepo bookings;
    private final HoldReferenceRepo references;
    private final BookingService service;
    private final InventoryCompensationService compensation;
    private final Duration retention;
    /** Where the next pass resumes when a backlog does not fit in one. */
    private volatile Cursor expiryCursor = START;

    private record Cursor(Instant expiresAt, UUID id) {}

    public BookingInventoryJob(BookingRepo bookings, HoldReferenceRepo references, BookingService service,
            InventoryCompensationService compensation,
            @Value("${ticketflow.booking.inventory-job.retention:P7D}") Duration retention) {
        this.bookings = bookings;
        this.references = references;
        this.service = service;
        this.compensation = compensation;
        this.retention = retention;
    }

    @Scheduled(fixedDelayString = "${ticketflow.booking.inventory-job.delay:PT30S}")
    public void run() {
        runOnce(Clock.systemUTC());
    }

    /** Reads the clock before each element: a slow pass must not hand out leases that are already over. */
    public void runOnce(Clock clock) {
        due(now(clock), HoldState.COMMITTING).stream().map(HoldReference::getBookingId).distinct()
                .forEach(bookingId -> isolated(bookingId, () -> service.resumeConfirmation(bookingId, now(clock))));

        expireOverdue(clock);

        due(now(clock), HoldState.REQUESTED, HoldState.RELEASE_PENDING)
                .forEach(line -> isolated(line.getBookingId(), () -> compensation.retry(line.getId(), now(clock))));

        List<UUID> settled = references.findPurgeableIds(now(clock).minus(retention), PageRequest.of(0, PURGE_BATCH));
        if (!settled.isEmpty()) references.deleteAllByIdInBatch(settled);
    }

    private void expireOverdue(Clock clock) {
        Cursor cursor = expiryCursor;
        for (int page = 0; page < EXPIRY_PAGES; page++) {
            List<BookingRepo.OverdueBooking> overdue = bookings.findOverdue(now(clock), cursor.expiresAt(),
                    cursor.id(), PageRequest.of(0, BATCH));
            for (BookingRepo.OverdueBooking booking : overdue)
                isolated(booking.getId(), () -> service.expire(booking.getId()));
            if (overdue.size() < BATCH) {
                cursor = START; // the end: the next pass retries the ones that failed
                break;
            }
            cursor = new Cursor(overdue.getLast().getExpiresAt(), overdue.getLast().getId());
        }
        expiryCursor = cursor;
    }

    private static Instant now(Clock clock) { return clock.instant().truncatedTo(ChronoUnit.MICROS); }

    private List<HoldReference> due(Instant now, HoldState... states) {
        return references.findTop50ByStateInAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAsc(
                List.of(states), now);
    }

    private void isolated(UUID bookingId, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException ex) {
            log.warn("Booking inventory job skipped bookingId={} error={}", bookingId,
                    InventoryCompensationService.errorCode(ex));
        }
    }
}
