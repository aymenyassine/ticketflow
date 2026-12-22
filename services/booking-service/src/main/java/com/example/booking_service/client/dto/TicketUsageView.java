package com.example.booking_service.client.dto;

import java.util.UUID;

public record TicketUsageView(UUID bookingId, boolean anyUsed, int usedCount) {
}
