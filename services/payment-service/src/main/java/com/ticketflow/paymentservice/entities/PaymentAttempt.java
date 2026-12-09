package com.ticketflow.paymentservice.entities;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payment_attempt",
        uniqueConstraints = @UniqueConstraint(columnNames = {"idempotency_key", "booking_id"}))
public class PaymentAttempt {

    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Version
    private long version;

    @Column(nullable = false) private UUID bookingId;
    @Column(nullable = false) private UUID customerId;
    @Column(nullable = false) private UUID eventId;

    @Column(name = "idempotency_key", nullable = false)
    private String idempotencyKey;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PaymentStatus status = PaymentStatus.PENDING;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    private Instant resolvedAt;
    private String failureReason;

    protected PaymentAttempt() {}

    public PaymentAttempt(UUID bookingId, UUID customerId, UUID eventId,
                          String idempotencyKey, BigDecimal amount) {
        this.bookingId = bookingId;
        this.customerId = customerId;
        this.eventId = eventId;
        this.idempotencyKey = idempotencyKey;
        this.amount = amount;
    }

    public void succeed() {
        if (status != PaymentStatus.PENDING)
            throw new IllegalStateException("Only PENDING can succeed");
        status = PaymentStatus.SUCCEEDED;
        resolvedAt = Instant.now();
    }

    public void fail(String reason) {
        if (status != PaymentStatus.PENDING)
            throw new IllegalStateException("Only PENDING can fail");
        status = PaymentStatus.FAILED;
        failureReason = reason;
        resolvedAt = Instant.now();
    }

    public void refund() {
        if (status != PaymentStatus.SUCCEEDED)
            throw new IllegalStateException("Only SUCCEEDED can be refunded");
        status = PaymentStatus.REFUNDED;
        resolvedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getBookingId() { return bookingId; }
    public UUID getCustomerId() { return customerId; }
    public UUID getEventId() { return eventId; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public BigDecimal getAmount() { return amount; }
    public PaymentStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getResolvedAt() { return resolvedAt; }
    public String getFailureReason() { return failureReason; }
}
