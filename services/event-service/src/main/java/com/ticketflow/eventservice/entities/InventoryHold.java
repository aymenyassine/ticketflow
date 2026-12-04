package com.ticketflow.eventservice.entities;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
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
    private UUID paymentId;

    @ElementCollection
    @CollectionTable(name = "inventory_commit_request", joinColumns = @JoinColumn(name = "hold_id"))
    @Column(name = "request_key", nullable = false)
    private Set<String> commitKeys = new HashSet<>();

    @Column(name = "idempotency_key", nullable = false) private String idempotencyKey;

    @Column(nullable = false) private int quantity;
    @Column(nullable = false) private String eventTitle;

    @Column(nullable = false, precision = 19, scale = 2) private BigDecimal priceSnapshot;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false) private HoldStatus status = HoldStatus.HOLD;

    @Column(nullable = false) private Instant createdAt;
    @Column(nullable = false) private Instant expiresAt;
    private Instant resolvedAt;

    @Version @Column(nullable = false, columnDefinition = "bigint default 0")
    private long version;

    protected InventoryHold() {}

    public InventoryHold(UUID tierId, UUID eventId, UUID bookingId, String idempotencyKey,
                         int quantity, String eventTitle, BigDecimal priceSnapshot,
                         Instant createdAt, Instant expiresAt) {
        this.tierId = tierId;
        this.eventId = eventId;
        this.bookingId = bookingId;
        this.idempotencyKey = idempotencyKey;
        this.quantity = quantity;
        this.eventTitle = eventTitle;
        this.priceSnapshot = priceSnapshot;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    public void commit(UUID paymentId, Instant now) {
        this.paymentId = paymentId;
        status = HoldStatus.COMMITTED;
        resolvedAt = now;
    }

    public void recordLegacyPayment(UUID paymentId) {
        this.paymentId = paymentId;
    }

    public void registerCommitKey(String key) {
        commitKeys.add(key);
    }

    public void release(Instant now) {
        status = HoldStatus.RELEASED;
        resolvedAt = now;
    }

    public void reverseCommit(Instant now) {
        status = HoldStatus.REVERSED;
        resolvedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getTierId() { return tierId; }
    public UUID getEventId() { return eventId; }
    public UUID getBookingId() { return bookingId; }
    public UUID getPaymentId() { return paymentId; }
    public int getQuantity() { return quantity; }
    public String getEventTitle() { return eventTitle; }
    public BigDecimal getPriceSnapshot() { return priceSnapshot; }
    public HoldStatus getStatus() { return status; }
    public Instant getExpiresAt() { return expiresAt; }
}
