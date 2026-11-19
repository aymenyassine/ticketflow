package com.ticketflow.customerservice.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Embedded;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import com.ticketflow.customerservice.exceptions.CustomerConflictException;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "customers")
public class Customer {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true)
    private String keycloakSubject;

    public Customer(String firstName, String lastName, String email, String phone, String subject) {
        this(firstName, lastName, email, phone);
        this.keycloakSubject = subject;
    }

    @Column(nullable = false)
    private String firstName;

    @Column(nullable = false)
    private String lastName;

    @Column(nullable = false, unique = true)
    private String email;

    private String phone;

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 16)
    private CustomerStatus status = CustomerStatus.ACTIVE;

    private Instant closedAt;

    @Embedded
    private CustomerPreferences preferences = new CustomerPreferences();

    protected Customer() {
        // required by JPA
    }

    public Customer(String firstName, String lastName, String email, String phone) {
        this.firstName = firstName;
        this.lastName = lastName;
        this.email = email;
        this.phone = phone;
    }

    public void update(String firstName, String lastName, String email, String phone) {
        requireActive();
        this.firstName = firstName;
        this.lastName = lastName;
        this.email = email;
        this.phone = phone;
    }

    public void updatePreferences(String locale, boolean transactionalEmails, boolean informationalEmails) {
        requireActive();
        preferences.update(locale, transactionalEmails, informationalEmails);
    }

    public void close() {
        if (status == CustomerStatus.CLOSED) return;
        status = CustomerStatus.CLOSED;
        closedAt = Instant.now();
        preferences.disableEmails();
    }

    public void linkTo(String subject) {
        requireActive();
        if (keycloakSubject != null && !keycloakSubject.equals(subject)) {
            throw new CustomerConflictException("Customer already linked");
        }
        keycloakSubject = subject;
    }

    public void requireActive() {
        if (status != CustomerStatus.ACTIVE) {
            throw new CustomerConflictException("Customer account is closed");
        }
    }

    public Long getId() { return id; }
    public String getFirstName() { return firstName; }
    public String getLastName() { return lastName; }
    public String getEmail() { return email; }
    public String getPhone() { return phone; }
    public Instant getCreatedAt() { return createdAt; }
    public CustomerStatus getStatus() { return status; }
    public Instant getClosedAt() { return closedAt; }
    public CustomerPreferences getPreferences() { return preferences; }
}
