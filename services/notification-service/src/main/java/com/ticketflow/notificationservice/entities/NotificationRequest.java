package com.ticketflow.notificationservice.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "notification_requests",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_notification_event_channel",
                columnNames = {"event_id", "channel"}))
public class NotificationRequest {

    @Id
    @Column(columnDefinition = "BINARY(16)")
    private UUID id;

    @Column(name = "event_id", nullable = false, columnDefinition = "BINARY(16)")
    private UUID eventId;

    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;

    @Column(name = "customer_id", nullable = false)
    private Long customerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private NotificationChannel channel;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private NotificationPurpose purpose;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private NotificationStatus status;

    @Column(name = "correlation_id", nullable = false, columnDefinition = "BINARY(16)")
    private UUID correlationId;

    @Column(nullable = false, length = 255)
    private String subject;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String body;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "sent_at")
    private Instant sentAt;

    protected NotificationRequest() {
    }

    public NotificationRequest(
            UUID eventId,
            String eventType,
            Long customerId,
            NotificationChannel channel,
            NotificationPurpose purpose,
            UUID correlationId,
            String subject,
            String body,
            Instant now) {
        this.id = UUID.randomUUID();
        this.eventId = eventId;
        this.eventType = eventType;
        this.customerId = customerId;
        this.channel = channel;
        this.purpose = purpose;
        this.status = NotificationStatus.PENDING;
        this.correlationId = correlationId;
        this.subject = subject;
        this.body = body;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void markSent(Instant now) {
        this.status = NotificationStatus.SENT;
        this.sentAt = now;
        this.updatedAt = now;
    }

    public void markSkippedOptOut(Instant now) {
        this.status = NotificationStatus.SKIPPED_OPT_OUT;
        this.updatedAt = now;
    }

    public void markFailed(Instant now) {
        this.status = NotificationStatus.FAILED;
        this.updatedAt = now;
    }

    public void markDlq(Instant now) {
        this.status = NotificationStatus.DLQ;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getEventId() {
        return eventId;
    }

    public String getEventType() {
        return eventType;
    }

    public Long getCustomerId() {
        return customerId;
    }

    public NotificationChannel getChannel() {
        return channel;
    }

    public NotificationPurpose getPurpose() {
        return purpose;
    }

    public NotificationStatus getStatus() {
        return status;
    }

    public UUID getCorrelationId() {
        return correlationId;
    }

    public String getSubject() {
        return subject;
    }

    public String getBody() {
        return body;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getSentAt() {
        return sentAt;
    }
}
