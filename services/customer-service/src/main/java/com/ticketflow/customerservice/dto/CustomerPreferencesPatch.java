package com.ticketflow.customerservice.dto;

import com.ticketflow.customerservice.entities.NotificationChannel;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.Map;

public record CustomerPreferencesPatch(
        @Pattern(regexp = "fr|en|ar") String locale,
        Boolean transactionalEmails,
        Boolean informationalEmails,
        Map<NotificationChannel, @NotNull Boolean> channels) {}
