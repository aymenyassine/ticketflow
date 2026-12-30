package com.ticketflow.ticketservice;

import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
public class TicketInternalController {
    private final TicketService service;

    TicketInternalController(TicketService service) {
        this.service = service;
    }

    @GetMapping("/internal/v1/bookings/{bookingId}/ticket-usage")
    public TicketService.Usage usage(@PathVariable UUID bookingId) {
        return service.usage(bookingId);
    }

    @PostMapping("/internal/v1/bookings/{bookingId}/tickets/cancel")
    public TicketService.CancelTicketsResult cancelTickets(
            @PathVariable UUID bookingId,
            @RequestBody TicketService.CancelTicketsRequest request) {
        return service.cancelTickets(bookingId, request == null ? null : request.ticketIds());
    }
}
