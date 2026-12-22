package com.example.booking_service.client.dto;

import java.util.UUID;

public record InventoryCommitRequest(UUID bookingId, UUID paymentId) {}
