package com.ticketflow.notificationservice.client;

import java.util.UUID;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

@FeignClient(name = "event-service")
public interface EventCatalogueFeignClient {

    @GetMapping("/api/v1/events/{id}")
    EventDetailsView getEvent(@PathVariable("id") UUID id);
}
