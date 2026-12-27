package com.ticketflow.ticketservice;

import java.util.UUID;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

@FeignClient(name = "booking-service")
public interface BookingTicketFeignClient {
    @GetMapping("/internal/v1/bookings/{id}/confirmed")
    ConfirmedBookingView confirmed(@PathVariable("id") UUID id, @RequestHeader("Authorization") String token);
}
