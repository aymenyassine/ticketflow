package com.ticketflow.paymentservice.entities;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "refund")
public class Refund {

    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false) private UUID paymentAttemptId;
    @Column(nullable = false, precision = 19, scale = 2) private BigDecimal amount;
    @Column(nullable = false) private Instant createdAt = Instant.now();
    @Column(nullable = false) private String reason;

    protected Refund() {}

    public Refund(UUID paymentAttemptId, BigDecimal amount, String reason) {
        this.paymentAttemptId = paymentAttemptId;
        this.amount = amount;
        this.reason = reason;
    }

    public UUID getId() { return id; }
    public UUID getPaymentAttemptId() { return paymentAttemptId; }
    public BigDecimal getAmount() { return amount; }
    public Instant getCreatedAt() { return createdAt; }
    public String getReason() { return reason; }
}
