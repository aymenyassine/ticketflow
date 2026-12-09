package com.example.booking_service.entities;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "booking_line")
public class BookingLine {

    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "booking_id", nullable = false)
    private Booking booking;

    @Column(nullable = false) private UUID eventId;
    @Column(nullable = false) private UUID tierId;
    @Column(nullable = false) private UUID inventoryHoldId;
    @Column(nullable = false) private int quantity;

    @Column(nullable = false, precision = 19, scale = 2) private BigDecimal unitPrice;
    @Column(nullable = false) private String eventTitle;
    @Column(nullable = false) private String tierLabel;

    protected BookingLine() {}

    public BookingLine(Booking booking, UUID eventId, UUID tierId, UUID inventoryHoldId,
                       int quantity, BigDecimal unitPrice, String eventTitle, String tierLabel) {
        this.booking = booking;
        this.eventId = eventId;
        this.tierId = tierId;
        this.inventoryHoldId = inventoryHoldId;
        this.quantity = quantity;
        this.unitPrice = unitPrice;
        this.eventTitle = eventTitle;
        this.tierLabel = tierLabel;
    }

    public UUID getId() { return id; }
    public Booking getBooking() { return booking; }
    public UUID getEventId() { return eventId; }
    public UUID getTierId() { return tierId; }
    public UUID getInventoryHoldId() { return inventoryHoldId; }
    public int getQuantity() { return quantity; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public String getEventTitle() { return eventTitle; }
    public String getTierLabel() { return tierLabel; }
}
