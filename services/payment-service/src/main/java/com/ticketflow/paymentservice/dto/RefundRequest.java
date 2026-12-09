package com.ticketflow.paymentservice.dto;

public record RefundRequest(String reason, String idempotencyKey) {
}
