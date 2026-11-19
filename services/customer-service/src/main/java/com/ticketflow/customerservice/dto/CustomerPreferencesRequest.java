package com.ticketflow.customerservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record CustomerPreferencesRequest(
        @NotBlank @Pattern(regexp = "fr|en|ar") String locale,
        @NotNull Boolean transactionalEmails,
        @NotNull Boolean informationalEmails) {
}
