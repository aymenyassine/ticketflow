package com.example.booking_service.entities;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Durable reference to one Event hold. It is written before Event is called, so a crash or a database
 * failure after the hold still leaves something to resume. booking_id has no foreign key because the
 * booking may never be saved.
 */
@Entity
@Table(name = "inventory_hold_reference",
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_hold_reference_key", columnNames = "hold_key"),
                @UniqueConstraint(name = "uq_hold_reference_line", columnNames = {"booking_id", "line_no"})},
        indexes = {
                @Index(name = "ix_hold_reference_due", columnList = "state, next_attempt_at"),
                @Index(name = "ix_hold_reference_unattached", columnList = "unattached_since")})
public class HoldReference {

    @Id private UUID id;
    @Version private Long version;
    @Column(nullable = false) private UUID bookingId;
    @Column(nullable = false) private int lineNo;
    @Column(nullable = false) private UUID eventId;
    @Column(nullable = false) private UUID tierId;
    @Column(nullable = false) private int quantity;
    @Column(nullable = false, length = 100) private String holdKey;
    private UUID holdId;
    private Instant holdExpiresAt;
    // VARCHAR rather than a MySQL ENUM, which ddl-auto never extends.
    @Enumerated(EnumType.STRING) @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 32) private HoldState state = HoldState.REQUESTED;
    @Column(nullable = false) private int attempts;
    private Instant nextAttemptAt;
    @Column(length = 40) private String lastError;
    @Column(nullable = false) private Instant createdAt;
    @Column(nullable = false) private Instant updatedAt;
    /** Last change of a line that never belonged to a saved booking; null once attached. Drives the purge. */
    private Instant unattachedSince;

    protected HoldReference() {}

    public HoldReference(UUID bookingId, int lineNo, UUID eventId, UUID tierId, int quantity,
            String holdKey, Instant now, Instant nextAttemptAt) {
        this.id = UUID.randomUUID();
        this.bookingId = bookingId;
        this.lineNo = lineNo;
        this.eventId = eventId;
        this.tierId = tierId;
        this.quantity = quantity;
        this.holdKey = holdKey;
        this.createdAt = now;
        this.updatedAt = now;
        this.unattachedSince = now;
        this.nextAttemptAt = nextAttemptAt;
    }

    /** Rebuilds the reference of a booking created before this table existed. */
    public static HoldReference legacy(UUID bookingId, int lineNo, BookingLine line, Instant expiresAt, Instant now) {
        HoldReference reference = new HoldReference(bookingId, lineNo, line.getEventId(), line.getTierId(),
                line.getQuantity(), "legacy-" + line.getInventoryHoldId(), now, null);
        reference.recordHold(line.getInventoryHoldId(), expiresAt);
        reference.moveTo(HoldState.HELD, null, now);
        return reference;
    }

    public void recordHold(UUID holdId, Instant holdExpiresAt) {
        this.holdId = holdId;
        this.holdExpiresAt = holdExpiresAt;
    }

    public void moveTo(HoldState next, Instant nextAttemptAt, Instant now) {
        if (!state.canTransitionTo(next))
            throw new IllegalStateException("Hold reference cannot move from " + state + " to " + next);
        state = next;
        attempts = 0;
        this.nextAttemptAt = nextAttemptAt;
        updatedAt = now;
        if (next == HoldState.HELD) unattachedSince = null;
        else if (unattachedSince != null) unattachedSince = now;
    }

    /** Gives up after the last attempt while keeping the attempt count for diagnosis. */
    public void fail(Instant now) {
        int spent = attempts;
        moveTo(HoldState.FAILED, null, now);
        attempts = spent;
    }

    /** Takes the next attempt; nextAttemptAt doubles as a lease against other instances. */
    public void claim(Instant leaseUntil, Instant now) {
        attempts++;
        nextAttemptAt = leaseUntil;
        updatedAt = now;
    }

    public void postpone(Instant nextAttemptAt, Instant now) {
        this.nextAttemptAt = nextAttemptAt;
        updatedAt = now;
    }

    public void recordError(String code) { lastError = code; }

    public UUID getId() { return id; }
    public UUID getBookingId() { return bookingId; }
    public int getLineNo() { return lineNo; }
    public UUID getEventId() { return eventId; }
    public UUID getTierId() { return tierId; }
    public int getQuantity() { return quantity; }
    public String getHoldKey() { return holdKey; }
    public UUID getHoldId() { return holdId; }
    public Instant getHoldExpiresAt() { return holdExpiresAt; }
    public HoldState getState() { return state; }
    public int getAttempts() { return attempts; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }
    public String getLastError() { return lastError; }
    public Instant getCreatedAt() { return createdAt; }
}
