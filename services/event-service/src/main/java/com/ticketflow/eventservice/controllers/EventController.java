package com.ticketflow.eventservice.controllers;

import com.ticketflow.eventservice.dto.EventResponse;
import com.ticketflow.eventservice.dto.EventSearchRequest;
import com.ticketflow.eventservice.dto.PublicEventPage;
import com.ticketflow.eventservice.service.EventCatalogueService;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

/**
 * Public catalogue routes. Only these GET endpoints are anonymous; organizer
 * management stays on the protected /api/v1/admin/events routes.
 */
@RestController
@RequestMapping("/api/v1/events")
public class EventController {
    private final EventCatalogueService catalogue;

    public EventController(EventCatalogueService catalogue) { this.catalogue = catalogue; }

    @GetMapping
    public PublicEventPage search(@RequestParam Map<String, String> parameters) {
        return catalogue.search(EventSearchRequest.fromParameters(parameters));
    }

    @GetMapping("/{id}")
    public EventResponse get(@PathVariable UUID id) { return catalogue.getPublished(id); }
}
