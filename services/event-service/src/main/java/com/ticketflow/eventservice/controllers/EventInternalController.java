package com.ticketflow.eventservice.controllers;

import com.ticketflow.eventservice.dto.HoldRequest;
import com.ticketflow.eventservice.dto.HoldResponse;
import com.ticketflow.eventservice.service.InventoryService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/internal/v1/inventory")
public class EventInternalController {

    private final InventoryService inventory;

    public EventInternalController(InventoryService inventory) {
        this.inventory = inventory;
    }

    @PostMapping("/hold")
    @ResponseStatus(HttpStatus.CREATED)
    public HoldResponse hold(@Valid @RequestBody HoldRequest request) {
        try {
            return inventory.hold(request);
        } catch (InventoryService.IdempotentHoldException ex) {
            return HoldResponse.from(ex.existing);
        }
    }

    @PostMapping("/{holdId}/commit")
    public HoldResponse commit(@PathVariable UUID holdId) {
        return inventory.commit(holdId);
    }

    @PostMapping("/{holdId}/release")
    public HoldResponse release(@PathVariable UUID holdId) {
        return inventory.release(holdId);
    }

    @PostMapping("/{holdId}/reverse-commit")
    public HoldResponse reverseCommit(@PathVariable UUID holdId) {
        return inventory.reverseCommit(holdId);
    }
}
