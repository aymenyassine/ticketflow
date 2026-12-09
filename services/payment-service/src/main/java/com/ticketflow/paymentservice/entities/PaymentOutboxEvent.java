package com.ticketflow.paymentservice.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "payment_outbox_events")
public class PaymentOutboxEvent {

    @Id
    @Column(name = "event_id", nullable = false)
    private UUID eventId;

    @Column(name = "event_type", nullable = false, length = 128)
    private String eventType;

    @Column(nullable = false)
    private int version;

    @Column(name = "occurred_at_utc", nullable = false)
    private Instant occurredAtUtc;

    @Column(name = "aggregate_id", nullable = false)
    private UUID aggregateId;

    @Column(name = "correlation_id", nullable = false)
    private UUID correlationId;

    @Column(name = "payload_json", nullable = false, columnDefinition = "TEXT")
    private String payloadJson;

    @Column(name = "sent_at")
    private Instant sentAt;

    @Column(name = "retry_count", nullable = false)
    private int retryCount;

    @Column(name = "dead_lettered_at")
    private Instant deadLetteredAt;

    @Column(name = "last_error", length = 500)
    private String lastError;

    protected PaymentOutboxEvent() {
    }

    public PaymentOutboxEvent(
            UUID eventId,
            String eventType,
            int version,
            Instant occurredAtUtc,
            UUID aggregateId,
            UUID correlationId,
            String payloadJson
    ) {
        this.eventId = Objects.requireNonNull(eventId, "eventId");
        this.eventType = Objects.requireNonNull(eventType, "eventType");
        this.version = version;
        this.occurredAtUtc = Objects.requireNonNull(occurredAtUtc, "occurredAtUtc");
        this.aggregateId = Objects.requireNonNull(aggregateId, "aggregateId");
        this.correlationId = Objects.requireNonNull(correlationId, "correlationId");
        this.payloadJson = Objects.requireNonNull(payloadJson, "payloadJson");
    }

    public void markSent(Instant when) {
        this.sentAt = Objects.requireNonNull(when, "when");
    }

    public int recordFailure(String error) {
        this.retryCount++;
        this.lastError = truncateError(error);
        return this.retryCount;
    }

    public void markDeadLettered(Instant when, String error) {
        this.deadLetteredAt = Objects.requireNonNull(when, "when");
        this.lastError = truncateError(error);
    }

    private static String truncateError(String error) {
        if (error == null) {
            return null;
        }
        return error.length() <= 500 ? error : error.substring(0, 500);
    }

    public UUID getEventId() {
        return eventId;
    }

    public String getEventType() {
        return eventType;
    }

    public int getVersion() {
        return version;
    }

    public Instant getOccurredAtUtc() {
        return occurredAtUtc;
    }

    public UUID getAggregateId() {
        return aggregateId;
    }

    public UUID getCorrelationId() {
        return correlationId;
    }

    public String getPayloadJson() {
        return payloadJson;
    }

    public Instant getSentAt() {
        return sentAt;
    }

    public int getRetryCount() {
        return retryCount;
    }

    public Instant getDeadLetteredAt() {
        return deadLetteredAt;
    }

    public String getLastError() {
        return lastError;
    }
}
