package com.ticketflow.notificationservice.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "delivery_attempts")
public class DeliveryAttempt {

    @Id
    @Column(columnDefinition = "BINARY(16)")
    private UUID id;

    @Column(name = "notification_request_id", nullable = false, columnDefinition = "BINARY(16)")
    private UUID notificationRequestId;

    @Column(name = "attempt_no", nullable = false)
    private int attemptNo;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private AttemptResult result;

    @Column(name = "error_code", length = 64)
    private String errorCode;

    @Column(name = "attempted_at", nullable = false)
    private Instant attemptedAt;

    protected DeliveryAttempt() {
    }

    public DeliveryAttempt(
            UUID notificationRequestId,
            int attemptNo,
            AttemptResult result,
            String errorCode,
            Instant attemptedAt) {
        this.id = UUID.randomUUID();
        this.notificationRequestId = notificationRequestId;
        this.attemptNo = attemptNo;
        this.result = result;
        this.errorCode = errorCode;
        this.attemptedAt = attemptedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getNotificationRequestId() {
        return notificationRequestId;
    }

    public int getAttemptNo() {
        return attemptNo;
    }

    public AttemptResult getResult() {
        return result;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public Instant getAttemptedAt() {
        return attemptedAt;
    }
}
