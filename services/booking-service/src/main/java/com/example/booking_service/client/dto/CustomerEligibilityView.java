package com.example.booking_service.client.dto;

public record CustomerEligibilityView(Long customerId, boolean active, boolean bookingAllowed) {
}
