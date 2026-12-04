package com.ticketflow.customerservice.controllers;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import com.ticketflow.customerservice.client.BookingObligationsClient;
import com.ticketflow.customerservice.service.CustomerService;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import com.jayway.jsonpath.JsonPath;

@SpringBootTest
@AutoConfigureMockMvc
class CustomerControllerTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean BookingObligationsClient bookings;
    @Autowired JdbcTemplate jdbc;
    @Autowired CustomerService customers;

    private static String body(String email) {
        return """
                {"firstName":"John","lastName":"Doe","email":"%s","phone":"+212600000000"}
                """.formatted(email);
    }

    private static String uniqueEmail() {
        return UUID.randomUUID() + "@example.com";
    }

    @Test
    void createThenGetThenDelete() throws Exception {
        when(bookings.obligations(anyLong(), anyString()))
                .thenReturn(new BookingObligationsClient.Obligations(false));
        String location = mockMvc.perform(post("/api/v1/customers").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(uniqueEmail())))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andReturn().getResponse().getHeader("Location");

        mockMvc.perform(get(URI.create(location)).with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstName").value("John"));

        mockMvc.perform(delete(URI.create(location)).with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isNoContent());

        mockMvc.perform(get(URI.create(location))
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.closedAt").isNotEmpty())
                .andExpect(jsonPath("$.firstName").value("John"));
    }

    @Test
    void rejectsInvalidEmail() throws Exception {
        mockMvc.perform(post("/api/v1/customers").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("not-an-email")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsDuplicateEmail() throws Exception {
        String email = uniqueEmail();
        mockMvc.perform(post("/api/v1/customers").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(email)))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/customers").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(email)))
                .andExpect(status().isConflict());
    }

    @Test
    void onlyAdminCanLinkAnExistingProfileAndCannotReassignIt() throws Exception {
        var admin = jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
        String subject = UUID.randomUUID().toString();
        var client = jwt().jwt(j -> j.subject(subject)).authorities(new SimpleGrantedAuthority("ROLE_CLIENT"));
        String location = mockMvc.perform(post("/api/v1/customers").with(admin)
                .contentType(MediaType.APPLICATION_JSON).content(body(uniqueEmail())))
                .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");
        var link = URI.create(location + "/identity/" + subject);
        mockMvc.perform(put(link).with(client)).andExpect(status().isForbidden());
        mockMvc.perform(put(link).with(admin)).andExpect(status().isNoContent());
        mockMvc.perform(put(link).with(admin)).andExpect(status().isNoContent());
        mockMvc.perform(put(URI.create(location + "/identity/" + UUID.randomUUID())).with(admin))
                .andExpect(status().isConflict());
        mockMvc.perform(get("/api/v1/customers/me").with(client)).andExpect(status().isOk());
    }

    @Test
    void profileIsLinkedOnlyToAuthenticatedSubject() throws Exception {
        var alice = jwt().jwt(j -> j.subject("alice")).authorities(new SimpleGrantedAuthority("ROLE_CLIENT"));
        var bob = jwt().jwt(j -> j.subject("bob")).authorities(new SimpleGrantedAuthority("ROLE_CLIENT"));
        mockMvc.perform(get("/api/v1/customers/me")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/customers/me").with(alice).contentType(MediaType.APPLICATION_JSON)
                .content(body(uniqueEmail()))).andExpect(status().isCreated());
        var profile = mockMvc.perform(get("/api/v1/customers/me").with(alice))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn().getResponse();
        Files.write(Path.of("target/customer-contract-response.json"), profile.getContentAsByteArray());
        mockMvc.perform(get("/api/v1/customers/me").with(bob)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/customers").with(alice)).andExpect(status().isForbidden());
        mockMvc.perform(get("/internal/v1/customers/me").with(alice)).andExpect(status().isForbidden());
        mockMvc.perform(get("/internal/v1/customers/me").with(jwt().jwt(j -> j.subject("alice"))
                .authorities(new SimpleGrantedAuthority("ROLE_CLIENT"), new SimpleGrantedAuthority("SCOPE_customer:self"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.email").doesNotExist());
    }

    @Test
    void profileAndChannelPreferencesArePatchedOnlyForTheOwner() throws Exception {
        var owner = jwt().jwt(j -> j.subject("preferences-owner")).authorities(new SimpleGrantedAuthority("ROLE_CLIENT"));
        var other = jwt().jwt(j -> j.subject("preferences-other")).authorities(new SimpleGrantedAuthority("ROLE_CLIENT"));
        mockMvc.perform(post("/api/v1/customers/me").with(owner)
                .contentType(MediaType.APPLICATION_JSON).content(body(uniqueEmail())))
                .andExpect(status().isCreated());
        mockMvc.perform(get("/api/v1/customers/me/preferences").with(owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.channels.EMAIL").value(true))
                .andExpect(jsonPath("$.channels.TELEGRAM").value(false));
        mockMvc.perform(patch("/api/v1/customers/me").with(owner).contentType(MediaType.APPLICATION_JSON)
                .content("{\"displayName\":\"Concertgoer\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.displayName").value("Concertgoer"))
                .andExpect(jsonPath("$.firstName").value("John"));
        mockMvc.perform(patch("/api/v1/customers/me/preferences").with(other).contentType(MediaType.APPLICATION_JSON)
                .content("{\"channels\":{\"TELEGRAM\":true}}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(patch("/api/v1/customers/me/preferences").with(owner).contentType(MediaType.APPLICATION_JSON)
                .content("{\"channels\":{\"TELEGRAM\":null}}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(patch("/api/v1/customers/me/preferences").with(owner).contentType(MediaType.APPLICATION_JSON)
                .content("{\"channels\":{\"TELEGRAM\":true,\"EMAIL\":false,\"IN_APP\":true}}"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/customers/me/preferences").with(owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.channels.EMAIL").value(false))
                .andExpect(jsonPath("$.channels.TELEGRAM").value(true))
                .andExpect(jsonPath("$.channels.IN_APP").value(true))
                .andExpect(jsonPath("$.transactionalEmails").value(true));
    }

    @Test
    void closureChecksBookingAuditsOnceAndAnonymizesOnlyAfterRetention() throws Exception {
        var owner = jwt().jwt(j -> j.subject("closure-owner")).authorities(
                new SimpleGrantedAuthority("ROLE_CLIENT"), new SimpleGrantedAuthority("SCOPE_customer:self"));
        String email = uniqueEmail();
        String created = mockMvc.perform(post("/api/v1/customers/me").with(owner)
                .contentType(MediaType.APPLICATION_JSON).content(body(email)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long id = ((Number) JsonPath.read(created, "$.id")).longValue();
        when(bookings.obligations(anyLong(), anyString())).thenReturn(null,
                new BookingObligationsClient.Obligations(true), new BookingObligationsClient.Obligations(false));
        mockMvc.perform(delete("/api/v1/customers/me").with(owner)).andExpect(status().isServiceUnavailable());
        mockMvc.perform(delete("/api/v1/customers/me").with(owner)).andExpect(status().isConflict());
        mockMvc.perform(get("/api/v1/customers/me").with(owner)).andExpect(jsonPath("$.status").value("ACTIVE"));
        mockMvc.perform(delete("/api/v1/customers/me").with(owner)).andExpect(status().isNoContent());
        mockMvc.perform(delete("/api/v1/customers/me").with(owner)).andExpect(status().isNoContent());
        mockMvc.perform(get("/internal/v1/customers/me/eligibility").with(owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.bookingAllowed").value(false));
        assertEquals(1, auditCount(id, "CustomerClosed"));
        customers.anonymizeExpiredCustomers();
        mockMvc.perform(get("/api/v1/customers/me").with(owner)).andExpect(jsonPath("$.email").value(email));
        jdbc.update("UPDATE customers SET closed_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minus(29, ChronoUnit.DAYS)), id);
        customers.anonymizeExpiredCustomers();
        mockMvc.perform(get("/api/v1/customers/me").with(owner)).andExpect(jsonPath("$.email").value(email));
        jdbc.update("UPDATE customers SET closed_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minus(31, ChronoUnit.DAYS)), id);
        customers.anonymizeExpiredCustomers();
        customers.anonymizeExpiredCustomers();
        mockMvc.perform(get("/api/v1/customers/me").with(owner))
                .andExpect(jsonPath("$.id").value(id)).andExpect(jsonPath("$.email").doesNotExist())
                .andExpect(jsonPath("$.phone").doesNotExist()).andExpect(jsonPath("$.anonymizedAt").isNotEmpty());
        assertEquals(1, auditCount(id, "CustomerAnonymized"));
    }

    @Test
    void notificationUsesCurrentPreferencesAndRequiresTheNotificationClient() throws Exception {
        var owner = jwt().jwt(j -> j.subject("notification-owner")).authorities(new SimpleGrantedAuthority("ROLE_CLIENT"));
        var notification = jwt().jwt(j -> j.claim("azp", "notification-service"))
                .authorities(new SimpleGrantedAuthority("SCOPE_customer:notify"));
        var otherClient = jwt().jwt(j -> j.claim("azp", "other-service"))
                .authorities(new SimpleGrantedAuthority("SCOPE_customer:notify"));
        String email = uniqueEmail();
        String created = mockMvc.perform(post("/api/v1/customers/me").with(owner)
                .contentType(MediaType.APPLICATION_JSON).content(body(email)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long id = ((Number) JsonPath.read(created, "$.id")).longValue();
        String recipient = "/internal/v1/customers/" + id + "/notification-recipient";
        mockMvc.perform(get(recipient).param("purpose", "TRANSACTIONAL").with(otherClient))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(recipient).param("purpose", "TRANSACTIONAL").with(notification))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value(email));
        mockMvc.perform(patch("/api/v1/customers/me/preferences").with(owner).contentType(MediaType.APPLICATION_JSON)
                .content("{\"channels\":{\"EMAIL\":false,\"TELEGRAM\":true,\"IN_APP\":true}}"))
                .andExpect(status().isOk());
        mockMvc.perform(get(recipient).param("purpose", "TRANSACTIONAL").with(notification))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(recipient).param("purpose", "TRANSACTIONAL").param("channel", "TELEGRAM")
                .with(notification)).andExpect(status().isForbidden());
        mockMvc.perform(get(recipient).param("purpose", "TRANSACTIONAL").param("channel", "IN_APP")
                .with(notification)).andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value(id)).andExpect(jsonPath("$.email").doesNotExist());
    }

    private int auditCount(long id, String event) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM customer_audit WHERE customer_id = ? AND event_type = ?",
                Integer.class, id, event);
    }
}
