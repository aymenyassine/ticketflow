package com.ticketflow.customerservice.dto;

public record CustomerEligibilityResponse(Long customerId, boolean active, boolean bookingAllowed) {
}
