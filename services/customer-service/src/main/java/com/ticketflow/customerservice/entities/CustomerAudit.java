package com.ticketflow.customerservice.entities;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
public class CustomerAudit {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false)
    private Long customerId;
    @Column(nullable = false, length = 32)
    private String eventType;
    @Column(nullable = false)
    private Instant occurredAt;

    protected CustomerAudit() {}

    public CustomerAudit(Long customerId, String eventType, Instant occurredAt) {
        this.customerId = customerId;
        this.eventType = eventType;
        this.occurredAt = occurredAt;
    }
}
