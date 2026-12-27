package com.ticketflow.customerservice.controllers;

import java.util.UUID;

import com.ticketflow.customerservice.dto.CustomerRequest;
import com.ticketflow.customerservice.dto.CustomerResponse;
import com.ticketflow.customerservice.service.CustomerService;
import com.ticketflow.security.audit.AuditService;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@RestController
@RequestMapping("/api/v1/customers")
public class CustomerController {

    private final CustomerService service;
    private final AuditService audit;

    public CustomerController(CustomerService service) {
        this(service, new AuditService());
    }

    @Autowired
    public CustomerController(CustomerService service, ObjectProvider<AuditService> auditProvider) {
        this(service, auditProvider.getIfAvailable(AuditService::new));
    }

    CustomerController(CustomerService service, AuditService audit) {
        this.service = service;
        this.audit = audit;
    }

    @PostMapping
    ResponseEntity<CustomerResponse> create(@Valid @RequestBody CustomerRequest request) {
        CustomerResponse created = CustomerResponse.from(service.create(request));
        audit.recordSuccess(currentActor(), "CUSTOMER_CREATE", "customer:" + created.id());
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}").buildAndExpand(created.id()).toUri();
        return ResponseEntity.created(location).body(created);
    }

    @GetMapping("/{id}")
    CustomerResponse get(@PathVariable Long id) {
        return CustomerResponse.from(service.get(id));
    }

    @GetMapping
    List<CustomerResponse> list() {
        return service.list().stream().map(CustomerResponse::from).toList();
    }

    @PutMapping("/{id}")
    CustomerResponse update(@PathVariable Long id, @Valid @RequestBody CustomerRequest request) {
        CustomerResponse updated = CustomerResponse.from(service.update(id, request));
        audit.recordSuccess(currentActor(), "CUSTOMER_UPDATE", "customer:" + id);
        return updated;
    }

    @PutMapping("/{id}/identity/{subject}")
    ResponseEntity<Void> linkExisting(@PathVariable Long id, @PathVariable UUID subject) {
        service.linkExisting(id, subject.toString());
        audit.recordSuccess(currentActor(), "CUSTOMER_LINK_IDENTITY", "customer:" + id);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt) {
        service.delete(id, jwt.getTokenValue());
        audit.recordSuccess(jwt != null ? jwt.getSubject() : currentActor(), "CUSTOMER_DELETE", "customer:" + id);
        return ResponseEntity.noContent().build();
    }

    private static String currentActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null ? auth.getName() : "system";
    }
}
