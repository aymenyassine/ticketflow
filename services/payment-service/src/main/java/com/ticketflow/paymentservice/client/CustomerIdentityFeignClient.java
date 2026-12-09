package com.ticketflow.paymentservice.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;

@FeignClient(name = "customer-service", contextId = "paymentCustomerClient")
public interface CustomerIdentityFeignClient {

    @GetMapping("/internal/v1/customers/me")
    CustomerView me(@RequestHeader("Authorization") String authorization);
}
