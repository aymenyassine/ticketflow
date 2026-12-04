package com.ticketflow.eventservice.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record InventoryCommitRequest(@NotNull UUID bookingId, @NotNull UUID paymentId) {
    @JsonAnySetter
    public void rejectUnknownProperty(String name, Object value) {
        throw new IllegalArgumentException("Unexpected property: " + name);
    }
}
