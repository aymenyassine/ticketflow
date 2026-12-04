package com.ticketflow.customerservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import com.ticketflow.customerservice.entities.NotificationChannel;
import java.util.Map;

public record CustomerPreferencesRequest(
        @NotBlank @Pattern(regexp = "fr|en|ar") String locale,
        @NotNull Boolean transactionalEmails,
        @NotNull Boolean informationalEmails,
        Map<NotificationChannel, @NotNull Boolean> channels) {
}
