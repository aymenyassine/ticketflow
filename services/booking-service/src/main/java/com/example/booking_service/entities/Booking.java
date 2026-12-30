package com.example.booking_service.entities;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "simple_bookings",
        uniqueConstraints = @UniqueConstraint(columnNames = {"idempotency_key", "customer_id"}),
        indexes = @Index(name = "ix_booking_status_expiry", columnList = "status, expires_at"))
public class Booking {

    // Assigned here: the same id is sent to Event before the booking is saved.
    @Id private UUID id;
    @Version private Long version;
    @Column(nullable = false) private Long customerId;
    @Column(nullable = false) private UUID eventId;
    @Column(nullable = false) private String eventTitle;
    @Column(nullable = false) private int quantity;
    @Column(nullable = false, precision = 19, scale = 2) private BigDecimal unitPrice;
    @Column(nullable = false, precision = 19, scale = 2) private BigDecimal totalPrice;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private BookingStatus status = BookingStatus.PENDING;
    @Column(nullable = false) private Instant createdAt = Instant.now();

    @Column(name = "idempotency_key") private String idempotencyKey;
    private Instant expiresAt;
    /** Payment being confirmed. Once set, the booking can no longer be cancelled or expired by a customer or the job. */
    private UUID confirmationPaymentId;

    @OneToMany(mappedBy = "booking", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<BookingLine> lines = new ArrayList<>();

    protected Booking() {}

    public Booking(Long customerId, UUID eventId, String eventTitle, int quantity, BigDecimal unitPrice) {
        this.id = UUID.randomUUID();
        this.customerId = customerId;
        this.eventId = eventId;
        this.eventTitle = eventTitle;
        this.quantity = quantity;
        this.unitPrice = unitPrice.setScale(2, RoundingMode.HALF_UP);
        this.totalPrice = this.unitPrice.multiply(BigDecimal.valueOf(quantity)).setScale(2, RoundingMode.HALF_UP);
    }

    public Booking(Long customerId, UUID eventId, String eventTitle, int quantity,
                   BigDecimal unitPrice, String idempotencyKey, Instant expiresAt) {
        this(customerId, eventId, eventTitle, quantity, unitPrice);
        this.idempotencyKey = idempotencyKey;
        this.expiresAt = expiresAt;
    }

    public Booking(UUID id, Long customerId, UUID eventId, String eventTitle, int quantity,
                   BigDecimal unitPrice, String idempotencyKey, Instant expiresAt) {
        this(customerId, eventId, eventTitle, quantity, unitPrice, idempotencyKey, expiresAt);
        this.id = id;
    }

    public void addLine(UUID eventId, UUID tierId, UUID inventoryHoldId,
                        int lineQuantity, BigDecimal lineUnitPrice, String lineEventTitle, String tierLabel) {
        BigDecimal scaledPrice = lineUnitPrice.setScale(2, RoundingMode.HALF_UP);
        this.lines.add(new BookingLine(this, eventId, tierId, inventoryHoldId,
                lineQuantity, scaledPrice, lineEventTitle, tierLabel));
        recalculateFromLines();
    }

    private void recalculateFromLines() {
        if (lines.isEmpty()) {
            return;
        }
        int totalQty = 0;
        BigDecimal sum = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        for (BookingLine line : lines) {
            totalQty += line.getQuantity();
            sum = sum.add(line.getUnitPrice().multiply(BigDecimal.valueOf(line.getQuantity())));
        }
        this.quantity = totalQty;
        this.totalPrice = sum.setScale(2, RoundingMode.HALF_UP);
        if (lines.size() == 1) {
            this.unitPrice = lines.get(0).getUnitPrice();
        } else if (totalQty > 0) {
            this.unitPrice = this.totalPrice.divide(BigDecimal.valueOf(totalQty), 2, RoundingMode.HALF_UP);
        }
    }

    public boolean isExpiredAt(Instant now) {
        return expiresAt != null && !expiresAt.isAfter(now);
    }

    /**
     * Whether seats were taken from the local inventory. Demo fixtures are inserted with a deadline but no
     * line and never reserved anything; bookings older than lines have neither.
     */
    public boolean hasLocalSeats() {
        return lines.isEmpty() ? expiresAt == null
                : lines.stream().allMatch(line -> line.getInventoryHoldId() == null);
    }

    public boolean isConfirming() {
        return status == BookingStatus.PENDING && confirmationPaymentId != null;
    }

    /** Status to show: an unpaid booking past its deadline is expired even before the job records it. */
    public BookingStatus effectiveStatus(Instant now) {
        return status == BookingStatus.PENDING && !isConfirming() && isExpiredAt(now)
                ? BookingStatus.EXPIRED : status;
    }

    public void beginConfirmation(UUID paymentId) {
        if (status != BookingStatus.PENDING)
            throw new IllegalStateException("Only a PENDING booking can be confirmed");
        if (confirmationPaymentId != null && !confirmationPaymentId.equals(paymentId))
            throw new IllegalStateException("Booking is being confirmed with another payment");
        confirmationPaymentId = paymentId;
    }

    public void confirm() {
        if (status != BookingStatus.PENDING)
            throw new IllegalStateException("Only a PENDING booking can be confirmed");
        status = BookingStatus.CONFIRMED;
    }

    public void cancel() {
        if (status != BookingStatus.PENDING)
            throw new IllegalStateException("Cannot cancel a " + status + " booking");
        status = BookingStatus.CANCELLED;
    }

    public void cancelConfirmed() {
        if (status != BookingStatus.PENDING && status != BookingStatus.CONFIRMED)
            throw new IllegalStateException("Cannot cancel a " + status + " booking");
        status = BookingStatus.CANCELLED;
    }

    public void expire() {
        if (status != BookingStatus.PENDING)
            throw new IllegalStateException("Only a PENDING booking can be expired");
        status = BookingStatus.EXPIRED;
    }

    public UUID getId() { return id; }
    public Long getCustomerId() { return customerId; }
    public UUID getEventId() { return eventId; }
    public String getEventTitle() { return eventTitle; }
    public int getQuantity() { return quantity; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public BigDecimal getTotalPrice() { return totalPrice; }
    public BookingStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public Instant getExpiresAt() { return expiresAt; }
    public UUID getConfirmationPaymentId() { return confirmationPaymentId; }
    public List<BookingLine> getLines() { return lines; }
}
