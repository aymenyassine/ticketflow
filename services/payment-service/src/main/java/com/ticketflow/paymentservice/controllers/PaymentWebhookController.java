package com.ticketflow.paymentservice.controllers;

import com.ticketflow.paymentservice.exceptions.BusinessRuleException;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/payments/webhook")
public class PaymentWebhookController {

    private static final long MAX_AGE_SECONDS = 300;

    @PostMapping
    public Map<String, String> handle(
            @RequestHeader(value = "X-Signature", required = false) String signature,
            @RequestHeader(value = "X-Timestamp", required = false) String timestamp,
            @RequestBody Map<String, Object> payload) {

        if (signature == null || timestamp == null)
            throw new BusinessRuleException("Missing webhook signature or timestamp");

        long ts;
        try { ts = Long.parseLong(timestamp); }
        catch (NumberFormatException e) { throw new BusinessRuleException("Invalid timestamp"); }

        if (Math.abs(Instant.now().getEpochSecond() - ts) > MAX_AGE_SECONDS)
            throw new BusinessRuleException("Webhook timestamp too old (replay protection)");

        // Signature verification would go here with a shared secret
        return Map.of("status", "received");
    }
}
