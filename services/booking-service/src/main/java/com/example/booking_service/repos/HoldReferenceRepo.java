package com.example.booking_service.repos;

import com.example.booking_service.entities.HoldReference;
import com.example.booking_service.entities.HoldState;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface HoldReferenceRepo extends JpaRepository<HoldReference, UUID> {
    List<HoldReference> findByBookingIdOrderByLineNo(UUID bookingId);

    List<HoldReference> findTop50ByStateInAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAsc(
            Collection<HoldState> states, Instant now);

    /** Settled lines whose booking was never saved. Lines of a booking stay: they would be rebuilt as legacy ones. */
    @Query("""
            select r.id from HoldReference r
            where r.unattachedSince <= :before and r.state in (REJECTED, RELEASED, EXPIRED)
            and not exists (select b.id from Booking b where b.id = r.bookingId)
            order by r.unattachedSince
            """)
    List<UUID> findPurgeableIds(Instant before, Pageable page);
}
