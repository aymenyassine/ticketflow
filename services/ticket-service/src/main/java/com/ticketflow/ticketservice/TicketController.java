package com.ticketflow.ticketservice;

import com.ticketflow.security.audit.AuditService;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/tickets")
public class TicketController {
    private final TicketService service;
    private final CustomerFeignClient customers;
    private final AuditService audit;

    TicketController(TicketService service, CustomerFeignClient customers) {
        this(service, customers, new AuditService());
    }

    @Autowired
    TicketController(TicketService service, CustomerFeignClient customers, ObjectProvider<AuditService> auditProvider) {
        this(service, customers, auditProvider.getIfAvailable(AuditService::new));
    }

    TicketController(TicketService service, CustomerFeignClient customers, AuditService audit) {
        this.service = service;
        this.customers = customers;
        this.audit = audit;
    }

    @GetMapping("/me")
    public ResponseEntity<List<TicketService.PersonalTicket>> mine(@AuthenticationPrincipal Jwt jwt) {
        CustomerFeignClient.Customer customer;
        try {
            customer = customers.me("Bearer " + jwt.getTokenValue());
        } catch (RuntimeException ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
        if (customer == null || customer.id() == null || customer.id() < 1)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.mine(customer.id()));
    }

    public record Scan(JsonNode code) {
        @Override public String toString() { return "Scan[redacted]"; }
    }

    @PostMapping("/verify")
    public TicketService.Verification verify(@AuthenticationPrincipal Jwt jwt, @RequestBody Scan scan) {
        if (scan.code == null || !scan.code.isString() || scan.code.asString().isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if (!(jwt.getClaim("ticket_events") instanceof Collection<?> events))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        TicketService.Verification result = service.verify(scan.code.asString(), events);
        audit.recordSuccess(jwt.getSubject(), "TICKET_VERIFY", "ticket:verification");
        return result;
    }
}
