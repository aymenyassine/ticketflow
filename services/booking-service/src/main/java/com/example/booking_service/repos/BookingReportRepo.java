package com.example.booking_service.repos;

import com.example.booking_service.entities.Booking;
import com.example.booking_service.entities.BookingStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * TF-031 — Requêtes d'agrégation pour les rapports de ventes et de capacité.
 * Séparé de BookingRepo pour conserver ce dernier non modifié.
 */
public interface BookingReportRepo extends JpaRepository<Booking, UUID> {

    // -------------------------------------------------------------------------
    // Rapports ADMIN — toutes les réservations dans une période
    // -------------------------------------------------------------------------
    @Query("""
            select b from Booking b
            where b.createdAt >= :from and b.createdAt < :to
            order by b.createdAt desc
            """)
    List<Booking> findAllInPeriod(@Param("from") Instant from, @Param("to") Instant to);

    // -------------------------------------------------------------------------
    // Rapports ORGANISATEUR — uniquement les événements de cet organisateur
    // -------------------------------------------------------------------------
    @Query("""
            select b from Booking b
            where b.eventId in :eventIds
            and b.createdAt >= :from and b.createdAt < :to
            order by b.createdAt desc
            """)
    List<Booking> findByEventIdsInPeriod(
            @Param("eventIds") List<UUID> eventIds,
            @Param("from") Instant from,
            @Param("to") Instant to);

    // -------------------------------------------------------------------------
    // Comptage par statut (admin)
    // -------------------------------------------------------------------------
    @Query("""
            select count(b) from Booking b
            where b.createdAt >= :from and b.createdAt < :to
            and b.status = :status
            """)
    long countByStatusInPeriod(
            @Param("status") BookingStatus status,
            @Param("from") Instant from,
            @Param("to") Instant to);

    // -------------------------------------------------------------------------
    // Comptage par statut (organisateur)
    // -------------------------------------------------------------------------
    @Query("""
            select count(b) from Booking b
            where b.eventId in :eventIds
            and b.createdAt >= :from and b.createdAt < :to
            and b.status = :status
            """)
    long countByEventIdsAndStatusInPeriod(
            @Param("eventIds") List<UUID> eventIds,
            @Param("status") BookingStatus status,
            @Param("from") Instant from,
            @Param("to") Instant to);

    // -------------------------------------------------------------------------
    // Capacité : réservations actives par événement
    // -------------------------------------------------------------------------
    @Query("""
            select b.eventId, count(b), sum(b.quantity)
            from Booking b
            where b.eventId in :eventIds
            and b.status in ('PENDING', 'CONFIRMED')
            group by b.eventId
            """)
    List<Object[]> activeReservationsByEvent(@Param("eventIds") List<UUID> eventIds);
}
