package com.example.booking_service.dto;

import java.util.List;
import java.util.UUID;

public record CancelBookingRequest(List<UUID> ticketIds) {}
