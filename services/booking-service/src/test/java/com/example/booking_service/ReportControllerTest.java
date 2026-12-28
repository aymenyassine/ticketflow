package com.example.booking_service;

import com.example.booking_service.dto.CapacityReportResponse;
import com.example.booking_service.dto.SalesReportResponse;
import com.example.booking_service.service.ReportService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TF-031 — Tests de sécurité et de routage de ReportController.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ReportControllerTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ReportService reportService;

    private static final LocalDate FROM = LocalDate.of(2026, 1, 1);
    private static final LocalDate TO = LocalDate.of(2026, 6, 30);

    @Test
    void unauthenticatedRequestsReturn401() throws Exception {
        mvc.perform(get("/api/v1/reports/sales")
                        .param("from", FROM.toString())
                        .param("to", TO.toString()))
                .andExpect(status().isUnauthorized());

        mvc.perform(get("/api/v1/reports/capacity")
                        .param("from", FROM.toString())
                        .param("to", TO.toString()))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(reportService);
    }

    @Test
    void clientRoleReturns403() throws Exception {
        var clientJwt = jwt().authorities(new SimpleGrantedAuthority("ROLE_CLIENT"));

        mvc.perform(get("/api/v1/reports/sales")
                        .param("from", FROM.toString())
                        .param("to", TO.toString())
                        .with(clientJwt))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/v1/reports/capacity")
                        .param("from", FROM.toString())
                        .param("to", TO.toString())
                        .with(clientJwt))
                .andExpect(status().isForbidden());

        verifyNoInteractions(reportService);
    }

    @Test
    void organizerRoleCallsOrganizerScopedMethodsAndReturns200() throws Exception {
        var organizerJwt = jwt()
                .jwt(builder -> builder.tokenValue("org-jwt-token"))
                .authorities(new SimpleGrantedAuthority("ROLE_ORGANISATEUR"));

        when(reportService.salesReportOrganizer(eq(FROM), eq(TO), anyString()))
                .thenReturn(new SalesReportResponse(
                        FROM, TO, "organizer", 3, 2, 1, 0,
                        new BigDecimal("300.00"), "MAD", Instant.now()));
        when(reportService.capacityReportOrganizer(eq(FROM), eq(TO), anyString()))
                .thenReturn(new CapacityReportResponse(
                        FROM, TO, "organizer", List.of(), Instant.now()));

        mvc.perform(get("/api/v1/reports/sales")
                        .param("from", FROM.toString())
                        .param("to", TO.toString())
                        .with(organizerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scope").value("organizer"));

        mvc.perform(get("/api/v1/reports/capacity")
                        .param("from", FROM.toString())
                        .param("to", TO.toString())
                        .with(organizerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scope").value("organizer"));

        verify(reportService).salesReportOrganizer(FROM, TO, "Bearer org-jwt-token");
        verify(reportService).capacityReportOrganizer(FROM, TO, "Bearer org-jwt-token");
    }

    @Test
    void adminRoleCallsAdminScopedMethodsAndReturns200() throws Exception {
        var adminJwt = jwt()
                .jwt(builder -> builder.tokenValue("admin-jwt-token"))
                .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));

        when(reportService.salesReportAdmin(any(), any()))
                .thenReturn(new SalesReportResponse(
                        FROM, TO, "admin:all", 10, 8, 1, 1,
                        new BigDecimal("1200.00"), "MAD", Instant.now()));
        when(reportService.capacityReportAdmin(eq(FROM), eq(TO), anyString()))
                .thenReturn(new CapacityReportResponse(
                        FROM, TO, "admin:all", List.of(), Instant.now()));

        mvc.perform(get("/api/v1/reports/sales")
                        .param("from", FROM.toString())
                        .param("to", TO.toString())
                        .with(adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scope").value("admin:all"));

        mvc.perform(get("/api/v1/reports/capacity")
                        .param("from", FROM.toString())
                        .param("to", TO.toString())
                        .with(adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scope").value("admin:all"));

        verify(reportService).salesReportAdmin(FROM, TO);
        verify(reportService).capacityReportAdmin(FROM, TO, "Bearer admin-jwt-token");
    }
}
