package com.ticketflow.customerservice.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CustomerProfilePatch(
        @Pattern(regexp = "(?s).*\\S.*") @Size(max = 255) String firstName,
        @Pattern(regexp = "(?s).*\\S.*") @Size(max = 255) String lastName,
        @Pattern(regexp = "(?s).*\\S.*") @Email @Size(max = 255) String email,
        @Size(max = 50) String phone,
        @Pattern(regexp = "(?s).*\\S.*") @Size(max = 255) String displayName) {}
