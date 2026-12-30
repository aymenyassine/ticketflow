package com.ticketflow.customerservice.dto;

import jakarta.validation.constraints.NotBlank;

public record AdminAccountRoleUpdateRequest(
        @NotBlank String role) {
}
