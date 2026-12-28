package com.example.booking_service.dto;

import com.example.booking_service.entities.BookingStatus;
import com.example.booking_service.entities.HoldState;
import java.time.Instant;
import java.util.UUID;

/** Customer-facing hold progress. holdState is null when the booking uses the local inventory. */
public record BookingHoldResponse(UUID bookingId, BookingStatus status, HoldState holdState,
        Instant expiresAt, boolean payable, Instant serverTime) {}
