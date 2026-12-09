package com.ticketflow.paymentservice.client;

import java.util.UUID;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;

@FeignClient(name = "booking-service", contextId = "bookingPaymentClient")
public interface BookingPaymentFeignClient {

    @GetMapping("/internal/v1/bookings/{bookingId}/payable")
    PayableBookingView getPayable(
            @PathVariable("bookingId") UUID bookingId,
            @RequestHeader("Authorization") String authorization);
}
