package com.ticketflow.customerservice.entities;

import jakarta.persistence.*;

@Entity
@Table(uniqueConstraints = @UniqueConstraint(columnNames = {"customer_id", "channel"}))
public class ChannelLink {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false)
    private Long customerId;
    @Enumerated(EnumType.STRING)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.VARCHAR)
    @Column(nullable = false, length = 16)
    private NotificationChannel channel;
    @Column(nullable = false)
    private String externalRecipient;

    protected ChannelLink() {}

    public String getExternalRecipient() { return externalRecipient; }
}
