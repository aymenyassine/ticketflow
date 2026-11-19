package com.ticketflow.eventservice.entities;

import com.ticketflow.eventservice.dto.EventRequest;
import com.ticketflow.eventservice.exceptions.BusinessRuleException;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Entity
public class TicketTier {
    @Id @GeneratedValue(strategy = GenerationType.UUID) private UUID id;
    @ManyToOne(optional = false, fetch = FetchType.LAZY) private Event event;
    @Column(nullable = false, length = 100) private String name;
    @Column(nullable = false, precision = 19, scale = 2) private BigDecimal price;
    private int capacity;
    private int maxPerOrder;
    private Instant salesStart;
    private Instant salesEnd;
    private boolean active;

    protected TicketTier() {}
    public TicketTier(Event event, EventRequest.Tier input) {
        this.event = event;
        name = input.name().trim();
        price = input.price();
        capacity = input.capacity();
        maxPerOrder = input.maxPerOrder();
        salesStart = input.salesStart().truncatedTo(ChronoUnit.MICROS);
        salesEnd = input.salesEnd().truncatedTo(ChronoUnit.MICROS);
        active = true;
        if (!salesStart.isBefore(salesEnd) || maxPerOrder > capacity)
            throw new BusinessRuleException("Invalid tier sale dates or order limit");
    }
    boolean matches(EventRequest.Tier input) {
        return name.equals(input.name().trim()) && price.compareTo(input.price()) == 0
                && capacity == input.capacity() && maxPerOrder == input.maxPerOrder()
                && salesStart.equals(input.salesStart().truncatedTo(ChronoUnit.MICROS)) && salesEnd.equals(input.salesEnd().truncatedTo(ChronoUnit.MICROS));
    }
    public void retire() { active = false; }
    public boolean isActive() { return active; }
    public UUID getId() { return id; }
    public String getName() { return name; }
    public BigDecimal getPrice() { return price; }
    public int getCapacity() { return capacity; }
    public int getMaxPerOrder() { return maxPerOrder; }
    public Instant getSalesStart() { return salesStart; }
    public Instant getSalesEnd() { return salesEnd; }
}
