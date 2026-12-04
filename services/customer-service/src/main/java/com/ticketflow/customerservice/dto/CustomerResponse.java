package com.ticketflow.customerservice.dto;

import com.ticketflow.customerservice.entities.Customer;
import com.ticketflow.customerservice.entities.CustomerStatus;
import java.time.Instant;

public record CustomerResponse(
        Long id,
        String firstName,
        String lastName,
        String email,
        String phone,
        String displayName,
        Instant createdAt,
        CustomerStatus status,
        Instant closedAt,
        Instant anonymizedAt) {

    public static CustomerResponse from(Customer c) {
        return new CustomerResponse(c.getId(), c.getFirstName(), c.getLastName(),
                c.getEmail(), c.getPhone(), c.getDisplayName(), c.getCreatedAt(),
                c.getStatus(), c.getClosedAt(), c.getAnonymizedAt());
    }
}
