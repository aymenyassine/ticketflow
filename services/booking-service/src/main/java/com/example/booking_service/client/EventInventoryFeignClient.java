package com.example.booking_service.client;

import com.example.booking_service.client.dto.InventoryCommitRequest;
import com.example.booking_service.client.dto.InventoryHoldRequest;
import com.example.booking_service.client.dto.InventoryHoldView;
import java.util.UUID;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

@FeignClient(name = "event-service", contextId = "eventInventoryClient")
public interface EventInventoryFeignClient {
    @PostMapping("/internal/v1/events/{eventId}/holds")
    InventoryHoldView hold(@PathVariable("eventId") UUID eventId,
            @RequestHeader("Authorization") String authorization,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody InventoryHoldRequest request);

    @DeleteMapping("/internal/v1/events/{eventId}/holds/{holdId}")
    void release(@PathVariable("eventId") UUID eventId, @PathVariable("holdId") UUID holdId,
            @RequestHeader("Authorization") String authorization);

    @PostMapping("/internal/v1/events/{eventId}/holds/{holdId}/commit")
    void commit(@PathVariable("eventId") UUID eventId, @PathVariable("holdId") UUID holdId,
            @RequestHeader("Authorization") String authorization,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody InventoryCommitRequest request);

    @PostMapping("/internal/v1/events/{eventId}/holds/{holdId}/reverse-commit")
    void reverseCommit(@PathVariable("eventId") UUID eventId, @PathVariable("holdId") UUID holdId,
            @RequestHeader("Authorization") String authorization,
            @RequestBody InventoryCommitRequest request);
}
