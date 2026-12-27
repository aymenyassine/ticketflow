package com.ticketflow.customerservice.controllers;

import com.ticketflow.customerservice.client.BookingObligationsClient;
import com.ticketflow.security.audit.AuditEntry;
import com.ticketflow.security.audit.AuditService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class CustomerAuditAndActuatorTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    AuditService auditService;

    @MockitoBean
    BookingObligationsClient bookings;

    @Test
    void publicHealthIsMinimalAndMetricsRequiresAdmin() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist())
                .andExpect(jsonPath("$.details").doesNotExist());

        mockMvc.perform(get("/actuator/metrics"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/actuator/metrics")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_CLIENT"))))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/actuator/metrics")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk());
    }

    @Test
    void adminCustomerCreateRecordsAuditEntryWithActorTimestampAndCorrelationId() throws Exception {
        String cid = UUID.randomUUID().toString();
        String email = UUID.randomUUID() + "@example.com";

        mockMvc.perform(post("/api/v1/customers")
                        .header("X-Correlation-ID", cid)
                        .with(jwt().jwt(j -> j.subject("admin-user-42"))
                                .authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName":"Audit","lastName":"Tester","email":"%s","phone":"+212600000001"}
                                """.formatted(email)))
                .andExpect(status().isCreated())
                .andExpect(header().string("X-Correlation-ID", cid));

        AuditEntry latest = auditService.recentEntries().getFirst();
        assertThat(latest.actor()).isEqualTo("admin-user-42");
        assertThat(latest.action()).isEqualTo("CUSTOMER_CREATE");
        assertThat(latest.resource()).startsWith("customer:");
        assertThat(latest.correlationId()).isEqualTo(cid);
        assertThat(latest.timestamp()).isNotNull();
    }
}
