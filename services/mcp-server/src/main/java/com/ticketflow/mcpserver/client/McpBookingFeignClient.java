package com.ticketflow.mcpserver.client;

import com.ticketflow.mcpserver.client.view.BookingStatusView;
import java.util.List;
import java.util.UUID;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;

@FeignClient(name = "booking-service")
public interface McpBookingFeignClient {

    @GetMapping("/api/v1/bookings/me")
    List<BookingStatusView> getMine(@RequestHeader("Authorization") String authorization);

    @GetMapping("/api/v1/bookings/{id}")
    BookingStatusView get(@PathVariable("id") UUID id, @RequestHeader("Authorization") String authorization);
}
