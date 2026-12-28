package com.ticketflow.mcpserver.client;

import com.ticketflow.mcpserver.client.view.PublicEventDetailView;
import com.ticketflow.mcpserver.client.view.PublicEventPageView;
import java.util.Map;
import java.util.UUID;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

@FeignClient(name = "event-service")
public interface McpEventFeignClient {

    @GetMapping("/api/v1/events")
    PublicEventPageView search(@RequestParam Map<String, String> parameters);

    @GetMapping("/api/v1/events/{id}")
    PublicEventDetailView get(@PathVariable("id") UUID id);
}
