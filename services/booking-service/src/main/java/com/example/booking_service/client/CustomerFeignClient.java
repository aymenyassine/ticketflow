package com.example.booking_service.client;

import com.example.booking_service.client.dto.CustomerView;
import com.example.booking_service.client.dto.CustomerEligibilityView;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;

@FeignClient(name = "customer-service")
public interface CustomerFeignClient {
    @GetMapping("/internal/v1/customers/me")
    CustomerView me(@RequestHeader("Authorization") String authorization);

    @GetMapping("/internal/v1/customers/me/eligibility")
    CustomerEligibilityView eligibility(@RequestHeader("Authorization") String authorization);
}
