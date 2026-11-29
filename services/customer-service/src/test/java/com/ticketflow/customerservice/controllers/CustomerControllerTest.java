package com.ticketflow.customerservice.controllers;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class CustomerControllerTest {

    @Autowired
    MockMvc mockMvc;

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
}
