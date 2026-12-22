package com.ticketflow.notificationservice.controllers;

import com.ticketflow.notificationservice.client.CustomerRecipientFeignClient;
import com.ticketflow.notificationservice.dto.NotificationResponse;
import com.ticketflow.notificationservice.service.NotificationService;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {

    private final NotificationService notificationService;
    private final CustomerRecipientFeignClient customerClient;

    public NotificationController(
            NotificationService notificationService,
            CustomerRecipientFeignClient customerClient) {
        this.notificationService = notificationService;
        this.customerClient = customerClient;
    }

    @GetMapping("/me")
    public List<NotificationResponse> myNotifications(@AuthenticationPrincipal Jwt jwt) {
        Long customerId = customerClient.currentCustomer("Bearer " + jwt.getTokenValue()).id();
        return notificationService.listForCustomer(customerId).stream()
                .map(NotificationResponse::from)
                .toList();
    }
}
