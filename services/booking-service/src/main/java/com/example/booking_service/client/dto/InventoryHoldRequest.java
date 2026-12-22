package com.example.booking_service.client.dto;

import java.util.UUID;

public record InventoryHoldRequest(UUID bookingId, UUID tierId, int quantity) {}
