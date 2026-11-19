package com.ticketflow.customerservice.service;

import com.ticketflow.customerservice.dto.CustomerRequest;
import com.ticketflow.customerservice.dto.CustomerEligibilityResponse;
import com.ticketflow.customerservice.dto.CustomerPreferencesRequest;
import com.ticketflow.customerservice.dto.CustomerPreferencesResponse;
import com.ticketflow.customerservice.dto.NotificationRecipientResponse;
import com.ticketflow.customerservice.entities.Customer;
import com.ticketflow.customerservice.entities.CustomerStatus;
import com.ticketflow.customerservice.entities.NotificationPurpose;
import com.ticketflow.customerservice.exceptions.CustomerConflictException;
import com.ticketflow.customerservice.exceptions.CustomerNotFoundException;
import com.ticketflow.customerservice.exceptions.DuplicateEmailException;
import com.ticketflow.customerservice.repos.CustomerRepo;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class CustomerService {

    private final CustomerRepo repo;

    public CustomerService(CustomerRepo repo) {
        this.repo = repo;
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
    public void delete(Long id) {
        locked(id).close();
    }

    public void closeBySubject(String subject) {
        lockedBySubject(subject).close();
    }

    @Transactional(readOnly = true)
    public CustomerPreferencesResponse preferences(String subject) {
        return CustomerPreferencesResponse.from(bySubject(subject).getPreferences());
    }

    public CustomerPreferencesResponse updatePreferences(String subject, CustomerPreferencesRequest request) {
        Customer customer = lockedBySubject(subject);
        customer.updatePreferences(request.locale(), request.transactionalEmails(), request.informationalEmails());
        return CustomerPreferencesResponse.from(customer.getPreferences());
    }

    @Transactional(readOnly = true)
    public CustomerEligibilityResponse eligibility(String subject) {
        Customer customer = bySubject(subject);
        boolean active = customer.getStatus() == CustomerStatus.ACTIVE;
        return new CustomerEligibilityResponse(customer.getId(), active, active);
    }

    @Transactional(readOnly = true)
    public NotificationRecipientResponse notificationRecipient(Long id, NotificationPurpose purpose) {
        Customer customer = get(id);
        if (customer.getStatus() != CustomerStatus.ACTIVE || !customer.getPreferences().allows(purpose)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Notification delivery is not allowed");
        }
        return new NotificationRecipientResponse(customer.getEmail());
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
