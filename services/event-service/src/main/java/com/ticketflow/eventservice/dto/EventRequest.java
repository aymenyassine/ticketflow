package com.ticketflow.eventservice.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record EventRequest(
        @NotBlank @Size(max = 255) String title,
        @NotBlank @Size(max = 2000) String description,
        @Size(max = 255) String venue,
        @NotNull @Future Instant startsAt,
        @DecimalMin("0.00") @Digits(integer = 17, fraction = 2) BigDecimal price,
        @Min(1) int capacity,
        UUID venueId, UUID categoryId, Instant endsAt,
        List<@NotNull @Valid Tier> tiers, @PositiveOrZero Long version) {

    public boolean usesCatalogue() {
        return venueId != null || categoryId != null || endsAt != null || tiers != null
                || (venue == null && price == null);
    }

    public record Tier(@NotBlank @Size(max = 100) String name,
            @NotNull @DecimalMin("0.00") @Digits(integer = 17, fraction = 2) BigDecimal price,
            @Positive int capacity, @Positive int maxPerOrder,
            @NotNull Instant salesStart, @NotNull Instant salesEnd) {}
}
