package com.ticketflow.eventservice.repos;

import java.time.Instant;
import org.springframework.data.jpa.repository.Query;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import java.util.Optional;
import com.ticketflow.eventservice.entities.Event;
import com.ticketflow.eventservice.entities.EventStatus;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EventRepo extends JpaRepository<Event, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Event e where e.id = :id")
    Optional<Event> findForInventory(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select e from Event e where e.catalogueVenue.id = :venueId and e.status = PUBLISHED
            and e.id <> :id and e.startsAt < :end and e.endsAt > :start
            """)
    List<Event> overlappingPublished(UUID venueId, Instant start, Instant end, UUID id);

    Optional<Event> findByIdAndOrganizerSubject(UUID id, String subject);
    List<Event> findByOrganizerSubjectOrderByStartsAtAsc(String subject);
    List<Event> findByStatusOrderByStartsAtAsc(EventStatus status);
    List<Event> findByStatusAndVenueIgnoreCaseOrderByStartsAtAsc(EventStatus status, String venue);
}
