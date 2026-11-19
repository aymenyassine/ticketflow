package com.ticketflow.eventservice.entities;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
public class Category {
    @Id @GeneratedValue(strategy = GenerationType.UUID) private UUID id;
    @Column(nullable = false) private String name;

    protected Category() {}
    public Category(String name) { this.name = name.trim(); }
    public UUID getId() { return id; }
    public String getName() { return name; }
}
