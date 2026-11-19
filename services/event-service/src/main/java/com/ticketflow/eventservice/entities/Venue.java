package com.ticketflow.eventservice.entities;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
public class Venue {
    @Id @GeneratedValue(strategy = GenerationType.UUID) private UUID id;
    @Column(nullable = false) private String name;
    @Column(nullable = false) private String city;

    private String address;

    protected Venue() {}
    public Venue(String name, String city, String address) {
        this.name = name.trim();
        this.city = city.trim();
        this.address = address == null ? null : address.trim();
    }
    public UUID getId() { return id; }
    public String getName() { return name; }
    public String getAddress() { return address; }
    public String getCity() { return city; }
}
