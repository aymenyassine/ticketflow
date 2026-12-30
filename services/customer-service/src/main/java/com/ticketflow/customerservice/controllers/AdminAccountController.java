package com.ticketflow.customerservice.controllers;

import com.ticketflow.customerservice.dto.AdminAccountCreateRequest;
import com.ticketflow.customerservice.dto.AdminAccountResponse;
import com.ticketflow.customerservice.dto.AdminAccountRoleUpdateRequest;
import com.ticketflow.customerservice.service.KeycloakAdminService;
import com.ticketflow.security.audit.AuditService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/customers/accounts")
public class AdminAccountController {

    private final KeycloakAdminService keycloakAdminService;
    private final AuditService audit;

    @Autowired
    public AdminAccountController(
            KeycloakAdminService keycloakAdminService,
            ObjectProvider<AuditService> auditProvider) {
        this.keycloakAdminService = keycloakAdminService;
        this.audit = auditProvider.getIfAvailable(AuditService::new);
    }

    @GetMapping
    public List<AdminAccountResponse> listAccounts() {
        return keycloakAdminService.listAccounts();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AdminAccountResponse createAccount(@Valid @RequestBody AdminAccountCreateRequest request) {
        AdminAccountResponse created = keycloakAdminService.createAccount(request);
        audit.recordSuccess(currentActor(), "ADMIN_ACCOUNT_CREATE", "account:" + created.id() + ":" + request.role());
        return created;
    }

    @PutMapping("/{id}/role")
    public AdminAccountResponse updateRole(
            @PathVariable String id,
            @Valid @RequestBody AdminAccountRoleUpdateRequest request) {
        AdminAccountResponse updated = keycloakAdminService.updateAccountRole(id, request.role());
        audit.recordSuccess(currentActor(), "ADMIN_ACCOUNT_ROLE_UPDATE", "account:" + id + ":" + request.role());
        return updated;
    }

    private static String currentActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null ? auth.getName() : "admin";
    }
}
