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
import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.MapKeyEnumerated;
import java.time.Instant;
import java.util.HashMap;
import java.util.EnumMap;
import java.util.Map;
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

    @Column(unique = true)
    private String email;

    private String phone;

    private String displayName;

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 16)
    private CustomerStatus status = CustomerStatus.ACTIVE;

    private Instant closedAt;

    private Instant anonymizedAt;

    @ElementCollection
    @CollectionTable(name = "customer_channel_preferences", joinColumns = @JoinColumn(name = "customer_id"))
    @MapKeyColumn(name = "channel", length = 16)
    @MapKeyEnumerated(EnumType.STRING)
    @org.hibernate.annotations.MapKeyJdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "enabled", nullable = false)
    private Map<NotificationChannel, Boolean> channels = new HashMap<>();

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

    public void patchDisplayName(String displayName) {
        requireActive();
        this.displayName = displayName.strip();
    }

    public void updateChannels(Map<NotificationChannel, Boolean> updates) {
        requireActive();
        channels.putAll(updates);
    }

    public Map<NotificationChannel, Boolean> effectiveChannels() {
        Map<NotificationChannel, Boolean> result = new EnumMap<>(NotificationChannel.class);
        for (var channel : NotificationChannel.values()) {
            result.put(channel, status == CustomerStatus.ACTIVE
                    && channels.getOrDefault(channel, channel == NotificationChannel.EMAIL));
        }
        return result;
    }

    public void close(Instant now) {
        status = CustomerStatus.CLOSED;
        closedAt = now;
        preferences.disableEmails();
    }

    public void anonymize(Instant now) {
        firstName = "Compte";
        lastName = "fermé";
        email = null;
        phone = null;
        displayName = null;
        channels.clear();
        preferences.update("fr", false, false);
        anonymizedAt = now;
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
    public String getKeycloakSubject() { return keycloakSubject; }
    public String getFirstName() { return firstName; }
    public String getLastName() { return lastName; }
    public String getEmail() { return email; }
    public String getPhone() { return phone; }
    public String getDisplayName() { return displayName == null ? firstName + " " + lastName : displayName; }
    public Instant getCreatedAt() { return createdAt; }
    public CustomerStatus getStatus() { return status; }
    public Instant getClosedAt() { return closedAt; }
    public Instant getAnonymizedAt() { return anonymizedAt; }
    public CustomerPreferences getPreferences() { return preferences; }
}
