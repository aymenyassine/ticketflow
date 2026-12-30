package com.example.booking_service.client;

import java.util.List;
import java.util.UUID;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

@FeignClient(name = "ticket-service", contextId = "ticketInternalClient")
public interface TicketInternalFeignClient {

    @PostMapping("/internal/v1/bookings/{bookingId}/tickets/cancel")
    CancelTicketsResult cancelTickets(
            @PathVariable("bookingId") UUID bookingId,
            @RequestHeader("Authorization") String authorization,
            @RequestBody CancelTicketsRequest request);

    record CancelTicketsRequest(List<UUID> ticketIds) {}

    record CancelledTicket(UUID ticketId, UUID bookingLineId) {}

    record CancelTicketsResult(UUID bookingId, List<CancelledTicket> cancelledTickets, int remainingValidCount) {}
}
