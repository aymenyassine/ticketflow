package com.ticketflow.customerservice.dto;

import java.util.List;

public record AdminAccountResponse(
        String id,
        String username,
        String firstName,
        String lastName,
        String email,
        boolean enabled,
        List<String> roles,
        Long customerId,
        String customerStatus) {
}
