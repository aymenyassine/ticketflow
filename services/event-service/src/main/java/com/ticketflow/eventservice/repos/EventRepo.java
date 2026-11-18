package com.ticketflow.eventservice.repos;

import java.util.Optional;

import com.ticketflow.eventservice.entities.Event;
import com.ticketflow.eventservice.entities.EventStatus;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EventRepo extends JpaRepository<Event, UUID> {
    Optional<Event> findByIdAndOrganizerSubject(UUID id, String subject);
    List<Event> findByOrganizerSubjectOrderByStartsAtAsc(String subject);
    List<Event> findByStatusOrderByStartsAtAsc(EventStatus status);
    List<Event> findByStatusAndVenueIgnoreCaseOrderByStartsAtAsc(EventStatus status, String venue);
}
