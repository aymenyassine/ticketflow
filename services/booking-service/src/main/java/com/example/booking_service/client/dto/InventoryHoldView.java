package com.example.booking_service.client.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record InventoryHoldView(UUID holdId, UUID eventId, UUID tierId, String title,
        int quantity, BigDecimal unitPrice, BigDecimal total, String currency, Instant expiresAt) {}
