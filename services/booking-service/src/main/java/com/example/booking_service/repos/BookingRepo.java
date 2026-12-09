package com.example.booking_service.repos;

import java.util.Optional;

import com.example.booking_service.entities.Booking;
import com.example.booking_service.entities.BookingStatus;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BookingRepo extends JpaRepository<Booking, UUID> {
    Optional<Booking> findByIdAndCustomerId(UUID id, Long customerId);

    List<Booking> findByCustomerIdOrderByCreatedAtDesc(Long customerId);

    boolean existsByCustomerIdAndStatus(Long customerId, BookingStatus status);

    Optional<Booking> findByIdempotencyKeyAndCustomerId(String idempotencyKey, Long customerId);
}
