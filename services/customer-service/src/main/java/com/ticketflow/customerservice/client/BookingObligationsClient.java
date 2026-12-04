package com.ticketflow.customerservice.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;

@FeignClient(name = "booking-service", url = "${ticketflow.customer.booking-url:}")
public interface BookingObligationsClient {
    @GetMapping("/internal/v1/bookings/customers/{customerId}/obligations")
    Obligations obligations(@PathVariable("customerId") Long customerId,
                            @RequestHeader("Authorization") String authorization);

    record Obligations(Boolean active) {}
}
