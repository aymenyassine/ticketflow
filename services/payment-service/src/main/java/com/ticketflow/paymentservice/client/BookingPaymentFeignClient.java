package com.ticketflow.paymentservice.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.UUID;

@FeignClient(name = "booking-service", contextId = "bookingPaymentClient")
public interface BookingPaymentFeignClient {

    @GetMapping("/internal/v1/bookings/{bookingId}/payable")
    PayableBookingView getPayable(@PathVariable UUID bookingId);
}
