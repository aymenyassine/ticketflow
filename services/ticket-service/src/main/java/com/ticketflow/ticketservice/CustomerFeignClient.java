package com.ticketflow.ticketservice;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

@FeignClient(name = "customer-service")
public interface CustomerFeignClient {
    record Customer(Long id) {}

    @GetMapping("/internal/v1/customers/me")
    Customer me(@RequestHeader("Authorization") String token);
}
