package com.ticketflow.customerservice.controllers;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketflow.customerservice.client.BookingObligationsClient;
import com.ticketflow.customerservice.dto.AdminAccountCreateRequest;
import com.ticketflow.customerservice.dto.AdminAccountResponse;
import com.ticketflow.customerservice.service.KeycloakAdminService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class AdminAccountControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private BookingObligationsClient bookings;

    @MockitoBean
    private KeycloakAdminService keycloakAdminService;

    @Test
    void rejectsNonAdminUsersWith403() throws Exception {
        mockMvc.perform(get("/api/v1/customers/accounts")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_CLIENT"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void allowsAdminToCreateAccountWithSpecificRole() throws Exception {
        AdminAccountResponse created = new AdminAccountResponse(
                "kc-org-1",
                "org_fest",
                "Sami",
                "Bennani",
                "sami@ticketflow.ma",
                true,
                List.of("ORGANISATEUR"),
                null,
                null);
        when(keycloakAdminService.createAccount(any(AdminAccountCreateRequest.class))).thenReturn(created);

        String body = """
                {
                  "username": "org_fest",
                  "firstName": "Sami",
                  "lastName": "Bennani",
                  "email": "sami@ticketflow.ma",
                  "password": "Password123!",
                  "role": "ORGANISATEUR"
                }
                """;

        mockMvc.perform(post("/api/v1/customers/accounts")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value("kc-org-1"))
                .andExpect(jsonPath("$.username").value("org_fest"))
                .andExpect(jsonPath("$.roles[0]").value("ORGANISATEUR"));
    }

    @Test
    void allowsAdminToUpdateUserRole() throws Exception {
        AdminAccountResponse updated = new AdminAccountResponse(
                "kc-staff-1",
                "agent_porte1",
                "Karim",
                "Idrissi",
                "karim@ticketflow.ma",
                true,
                List.of("STAFF"),
                null,
                null);
        when(keycloakAdminService.updateAccountRole(eq("kc-staff-1"), eq("STAFF"))).thenReturn(updated);

        mockMvc.perform(put("/api/v1/customers/accounts/kc-staff-1/role")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"STAFF\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles[0]").value("STAFF"));
    }
}
