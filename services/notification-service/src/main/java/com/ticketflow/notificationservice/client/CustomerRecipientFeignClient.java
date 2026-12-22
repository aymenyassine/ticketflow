package com.ticketflow.notificationservice.client;

import com.ticketflow.notificationservice.entities.NotificationChannel;
import com.ticketflow.notificationservice.entities.NotificationPurpose;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

@FeignClient(name = "customer-service")
public interface CustomerRecipientFeignClient {

    @GetMapping("/internal/v1/customers/{id}/notification-recipient")
    RecipientView notificationRecipient(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("id") Long customerId,
            @RequestParam("purpose") NotificationPurpose purpose,
            @RequestParam("channel") NotificationChannel channel);

    @GetMapping("/internal/v1/customers/me")
    CustomerIdentityView currentCustomer(@RequestHeader("Authorization") String authorization);
}
