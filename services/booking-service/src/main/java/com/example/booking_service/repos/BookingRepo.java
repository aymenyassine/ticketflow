package com.example.booking_service.repos;

import java.util.Optional;

import com.example.booking_service.entities.Booking;
import com.example.booking_service.entities.BookingStatus;
import java.util.List;
import java.util.UUID;
import java.time.Instant;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface BookingRepo extends JpaRepository<Booking, UUID> {
    Optional<Booking> findByIdAndCustomerId(UUID id, Long customerId);

    List<Booking> findByCustomerIdOrderByCreatedAtDesc(Long customerId);

    boolean existsByCustomerIdAndStatus(Long customerId, BookingStatus status);

    Optional<Booking> findByIdempotencyKeyAndCustomerId(String idempotencyKey, Long customerId);

    /** Overdue unpaid bookings after a cursor, so that one that cannot expire never hides the next ones. */
    @Query("""
            select b.id as id, b.expiresAt as expiresAt from Booking b
            where b.status = PENDING and b.expiresAt <= :now and b.confirmationPaymentId is null
            and b.expiresAt >= :afterExpiry and (b.expiresAt > :afterExpiry or b.id > :afterId)
            order by b.expiresAt, b.id
            """)
    List<OverdueBooking> findOverdue(Instant now, Instant afterExpiry, UUID afterId, Pageable page);

    interface OverdueBooking {
        UUID getId();
        Instant getExpiresAt();
    }
}
