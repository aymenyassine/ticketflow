package com.ticketflow.eventservice.controllers;

import com.ticketflow.eventservice.dto.*;
import com.ticketflow.eventservice.service.EventService;
import jakarta.validation.Valid;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/events")
public class EventAdminController {
    private final EventService service;
    public EventAdminController(EventService service) { this.service = service; }
    @GetMapping public List<EventResponse> list(JwtAuthenticationToken actor) { return service.listAll(actor); }
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    public EventResponse create(JwtAuthenticationToken actor, @Valid @RequestBody EventRequest request) { return service.create(request, actor); }
    @GetMapping("/{id}") public EventResponse get(JwtAuthenticationToken actor, @PathVariable UUID id) { return service.get(id, actor); }
    @PutMapping("/{id}") public EventResponse update(JwtAuthenticationToken actor, @PathVariable UUID id, @Valid @RequestBody EventRequest request) {
        return service.update(id, request, actor);
    }
    @PostMapping("/{id}/publish") public EventResponse publish(JwtAuthenticationToken actor, @PathVariable UUID id) { return service.publish(id, actor); }
    @PostMapping("/{id}/close") public EventResponse close(JwtAuthenticationToken actor, @PathVariable UUID id) { return service.close(id, actor); }
}
