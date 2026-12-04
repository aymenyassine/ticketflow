package com.ticketflow.customerservice.service;

import com.ticketflow.customerservice.dto.CustomerRequest;
import com.ticketflow.customerservice.dto.CustomerEligibilityResponse;
import com.ticketflow.customerservice.dto.CustomerPreferencesRequest;
import com.ticketflow.customerservice.dto.CustomerPreferencesResponse;
import com.ticketflow.customerservice.dto.CustomerPreferencesPatch;
import com.ticketflow.customerservice.dto.CustomerProfilePatch;
import com.ticketflow.customerservice.dto.NotificationRecipientResponse;
import com.ticketflow.customerservice.client.BookingObligationsClient;
import com.ticketflow.customerservice.entities.Customer;
import com.ticketflow.customerservice.entities.CustomerAudit;
import com.ticketflow.customerservice.entities.CustomerStatus;
import com.ticketflow.customerservice.entities.NotificationChannel;
import com.ticketflow.customerservice.entities.NotificationPurpose;
import com.ticketflow.customerservice.exceptions.CustomerConflictException;
import com.ticketflow.customerservice.exceptions.CustomerNotFoundException;
import com.ticketflow.customerservice.exceptions.DuplicateEmailException;
import com.ticketflow.customerservice.repos.CustomerRepo;
import com.ticketflow.customerservice.repos.ChannelLinkRepo;
import feign.FeignException;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class CustomerService {

    private final CustomerRepo repo;
    private final ChannelLinkRepo channelLinks;
    private final BookingObligationsClient bookings;
    private final RetentionPolicy retention;
    private final EntityManager entityManager;

    public CustomerService(CustomerRepo repo, ChannelLinkRepo channelLinks, BookingObligationsClient bookings,
            RetentionPolicy retention, EntityManager entityManager) {
        this.repo = repo;
        this.channelLinks = channelLinks;
        this.bookings = bookings;
        this.retention = retention;
        this.entityManager = entityManager;
    }

    public Customer create(CustomerRequest request) {
        return create(request, null);
    }

    public Customer create(CustomerRequest request, String subject) {
        if (subject != null && repo.existsByKeycloakSubject(subject)) {
            throw new CustomerConflictException("A profile already exists for this identity");
        }
        String email = normalize(request.email());
        if (repo.existsByEmail(email)) {
            throw new DuplicateEmailException(email);
        }
        return repo.save(new Customer(
                request.firstName().trim(), request.lastName().trim(), email, phone(request.phone()), subject));
    }

    @Transactional(readOnly = true)
    public Customer get(Long id) {
        return repo.findById(id).orElseThrow(() -> new CustomerNotFoundException(id));
    }

    @Transactional(readOnly = true)
    public List<Customer> list() {
        return repo.findAll();
    }

    @Transactional(readOnly = true)
    public Customer bySubject(String subject) {
        return repo.findByKeycloakSubject(subject).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    public void linkExisting(Long id, String subject) {
        locked(id).linkTo(subject);
    }

    public Customer update(Long id, CustomerRequest request) {
        return apply(locked(id), request);
    }

    public Customer updateBySubject(String subject, CustomerRequest request) {
        return apply(lockedBySubject(subject), request);
    }

    public Customer patchBySubject(String subject, CustomerProfilePatch request) {
        Customer customer = lockedBySubject(subject);
        apply(customer, new CustomerRequest(
                Objects.requireNonNullElse(request.firstName(), customer.getFirstName()),
                Objects.requireNonNullElse(request.lastName(), customer.getLastName()),
                request.email() == null ? customer.getEmail() : request.email(),
                request.phone() == null ? customer.getPhone() : request.phone()));
        if (request.displayName() != null) {
            customer.patchDisplayName(request.displayName());
        }
        return customer;
    }

    private Customer apply(Customer customer, CustomerRequest request) {
        customer.requireActive();
        String email = normalize(request.email());
        if (!customer.getEmail().equals(email) && repo.existsByEmail(email)) {
            throw new DuplicateEmailException(email);
        }
        customer.update(request.firstName().trim(), request.lastName().trim(), email, phone(request.phone()));
        return customer;
    }

    // Keep the numeric ID and identity binding for historical reservations.
    public void delete(Long id, String token) {
        close(locked(id), token);
    }

    public void closeBySubject(String subject, String token) {
        close(lockedBySubject(subject), token);
    }

    private void close(Customer customer, String token) {
        if (customer.getStatus() == CustomerStatus.CLOSED) {
            return;
        }
        if (!retention.configured()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Customer retention policy is not configured");
        }
        BookingObligationsClient.Obligations obligations;
        try {
            obligations = bookings.obligations(customer.getId(), "Bearer " + token);
        } catch (FeignException ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Booking obligations are unavailable", ex);
        }
        if (obligations == null || obligations.active() == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Booking obligations are unavailable");
        }
        if (obligations.active()) {
            throw new CustomerConflictException("Customer has active booking obligations");
        }
        Instant now = Instant.now();
        customer.close(now);
        entityManager.persist(new CustomerAudit(customer.getId(), "CustomerClosed", now));
    }

    @Scheduled(fixedDelayString = "${ticketflow.customer.retention-check-delay:PT1H}")
    public void anonymizeExpiredCustomers() {
        Instant now = Instant.now();
        retention.cutoff(now).ifPresent(cutoff -> {
            for (Customer customer : repo.findByStatusAndAnonymizedAtIsNullAndClosedAtLessThanEqualOrderByClosedAt(
                    CustomerStatus.CLOSED, cutoff, PageRequest.of(0, 100))) {
                channelLinks.deleteByCustomerId(customer.getId());
                customer.anonymize(now);
                entityManager.persist(new CustomerAudit(customer.getId(), "CustomerAnonymized", now));
            }
        });
    }

    @Transactional(readOnly = true)
    public CustomerPreferencesResponse preferences(String subject) {
        return CustomerPreferencesResponse.from(bySubject(subject));
    }

    public CustomerPreferencesResponse updatePreferences(String subject, CustomerPreferencesRequest request) {
        Customer customer = lockedBySubject(subject);
        customer.updatePreferences(request.locale(), request.transactionalEmails(), request.informationalEmails());
        if (request.channels() != null) {
            customer.updateChannels(request.channels());
        }
        return CustomerPreferencesResponse.from(customer);
    }

    public CustomerPreferencesResponse patchPreferences(String subject, CustomerPreferencesPatch request) {
        Customer customer = lockedBySubject(subject);
        var previous = customer.getPreferences();
        customer.updatePreferences(Objects.requireNonNullElse(request.locale(), previous.getLocale()),
                Objects.requireNonNullElse(request.transactionalEmails(), previous.isTransactionalEmails()),
                Objects.requireNonNullElse(request.informationalEmails(), previous.isInformationalEmails()));
        if (request.channels() != null) {
            customer.updateChannels(request.channels());
        }
        return CustomerPreferencesResponse.from(customer);
    }

    @Transactional(readOnly = true)
    public CustomerEligibilityResponse eligibility(String subject) {
        Customer customer = bySubject(subject);
        boolean active = customer.getStatus() == CustomerStatus.ACTIVE;
        return new CustomerEligibilityResponse(customer.getId(), active, active);
    }

    @Transactional(readOnly = true)
    public NotificationRecipientResponse notificationRecipient(Long id, NotificationPurpose purpose,
            NotificationChannel channel) {
        Customer customer = get(id);
        if (!customer.effectiveChannels().get(channel)) {
            throw deliveryDenied();
        }
        return switch (channel) {
            case EMAIL -> {
                if (!customer.getPreferences().allows(purpose)) {
                    throw deliveryDenied();
                }
                yield new NotificationRecipientResponse(customer.getEmail(), null, null);
            }
            case TELEGRAM -> new NotificationRecipientResponse(null, channelLinks.findByCustomerIdAndChannel(id, channel)
                    .orElseThrow(this::deliveryDenied).getExternalRecipient(), null);
            case IN_APP -> new NotificationRecipientResponse(null, null, id);
        };
    }

    private ResponseStatusException deliveryDenied() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, "Notification delivery is not allowed");
    }

    private Customer locked(Long id) {
        return repo.findByIdForUpdate(id).orElseThrow(() -> new CustomerNotFoundException(id));
    }

    private Customer lockedBySubject(String subject) {
        return repo.findBySubjectForUpdate(subject).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private String phone(String phone) {
        return phone == null || phone.isBlank() ? null : phone.trim();
    }
}
