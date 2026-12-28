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
}
