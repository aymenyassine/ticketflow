package com.ticketflow.eventservice.controllers;

import com.ticketflow.eventservice.dto.HoldRequest;
import com.ticketflow.eventservice.dto.HoldResponse;
import com.ticketflow.eventservice.dto.InventoryCommitRequest;
import com.ticketflow.eventservice.service.InventoryService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping(EventInternalController.HOLDS)
public class EventInternalController {

    public static final String HOLDS = "/internal/v1/events/{eventId}/holds";
    private final InventoryService inventory;

    public EventInternalController(InventoryService inventory) {
        this.inventory = inventory;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public HoldResponse hold(@PathVariable UUID eventId,
                             @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 255) String key,
                             @Valid @RequestBody HoldRequest request) {
        return inventory.hold(eventId, key, request);
    }

    @PostMapping("/{holdId}/commit")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void commit(@PathVariable UUID eventId, @PathVariable UUID holdId,
                       @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 255) String key,
                       @Valid @RequestBody InventoryCommitRequest request) {
        inventory.commit(eventId, holdId, key, request);
    }

    @DeleteMapping("/{holdId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void release(@PathVariable UUID eventId, @PathVariable UUID holdId) {
        inventory.release(eventId, holdId);
    }

    @PostMapping("/{holdId}/reverse-commit")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reverseCommit(@PathVariable UUID eventId, @PathVariable UUID holdId,
                              @Valid @RequestBody InventoryCommitRequest request) {
        inventory.reverseCommit(eventId, holdId, request);
    }
}
