package com.ticketflow.eventservice.entities;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "inventory_hold",
        uniqueConstraints = @UniqueConstraint(columnNames = {"idempotency_key", "tier_id"}))
public class InventoryHold {

    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false) private UUID tierId;
    @Column(nullable = false) private UUID eventId;
    @Column(nullable = false) private UUID bookingId;

    @Column(name = "idempotency_key", nullable = false) private String idempotencyKey;

    @Column(nullable = false) private int quantity;

    @Column(nullable = false, precision = 19, scale = 2) private BigDecimal priceSnapshot;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false) private HoldStatus status = HoldStatus.HOLD;

    @Column(nullable = false) private Instant createdAt = Instant.now();
    @Column(nullable = false) private Instant expiresAt;
    private Instant resolvedAt;

    @Version @Column(nullable = false, columnDefinition = "bigint default 0")
    private long version;

    protected InventoryHold() {}

    public InventoryHold(UUID tierId, UUID eventId, UUID bookingId, String idempotencyKey,
                         int quantity, BigDecimal priceSnapshot, Instant expiresAt) {
        this.tierId = tierId;
        this.eventId = eventId;
        this.bookingId = bookingId;
        this.idempotencyKey = idempotencyKey;
        this.quantity = quantity;
        this.priceSnapshot = priceSnapshot;
        this.expiresAt = expiresAt;
    }

    public void commit() {
        if (status != HoldStatus.HOLD) throw new IllegalStateException("Only a HOLD can be committed");
        status = HoldStatus.COMMITTED;
        resolvedAt = Instant.now();
    }

    public void release() {
        if (status != HoldStatus.HOLD && status != HoldStatus.COMMITTED)
            throw new IllegalStateException("Cannot release a " + status + " hold");
        status = HoldStatus.RELEASED;
        resolvedAt = Instant.now();
    }

    public void expire() {
        if (status != HoldStatus.HOLD) throw new IllegalStateException("Only a HOLD can be expired");
        status = HoldStatus.EXPIRED;
        resolvedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getTierId() { return tierId; }
    public UUID getEventId() { return eventId; }
    public UUID getBookingId() { return bookingId; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public int getQuantity() { return quantity; }
    public BigDecimal getPriceSnapshot() { return priceSnapshot; }
    public HoldStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getResolvedAt() { return resolvedAt; }
}
