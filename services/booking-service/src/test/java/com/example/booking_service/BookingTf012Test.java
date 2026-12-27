package com.example.booking_service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.example.booking_service.client.CustomerFeignClient;
import com.example.booking_service.client.EventCatalogueFeignClient;
import com.example.booking_service.client.dto.CustomerEligibilityView;
import com.example.booking_service.client.dto.CustomerView;
import com.example.booking_service.client.dto.EventView;
import com.example.booking_service.entities.Booking;
import com.example.booking_service.entities.BookingStatus;
import com.example.booking_service.repos.BookingRepo;
import com.example.booking_service.repos.SeatInventoryRepo;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BookingTf012Test {

    @Autowired MockMvc mvc;
    @Autowired BookingRepo bookingRepo;
    @Autowired SeatInventoryRepo seatInventoryRepo;
    @MockitoBean CustomerFeignClient customers;
    @MockitoBean EventCatalogueFeignClient events;

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void enforcesLegalAndIllegalStateTransitions() {
        Booking b1 = new Booking(1L, UUID.randomUUID(), "Concert", 1, new BigDecimal("50.00"));
        assertEquals(BookingStatus.PENDING, b1.getStatus());
        b1.confirm();
        assertEquals(BookingStatus.CONFIRMED, b1.getStatus());
        assertThrows(IllegalStateException.class, b1::confirm);
        assertThrows(IllegalStateException.class, b1::cancel);
        assertThrows(IllegalStateException.class, b1::expire);

        Booking b2 = new Booking(1L, UUID.randomUUID(), "Concert", 1, new BigDecimal("50.00"));
        b2.cancel();
        assertEquals(BookingStatus.CANCELLED, b2.getStatus());
        assertThrows(IllegalStateException.class, b2::cancel);
        assertThrows(IllegalStateException.class, b2::confirm);
        assertThrows(IllegalStateException.class, b2::expire);

        Booking b3 = new Booking(1L, UUID.randomUUID(), "Concert", 1, new BigDecimal("50.00"));
        b3.expire();
        assertEquals(BookingStatus.EXPIRED, b3.getStatus());
        assertThrows(IllegalStateException.class, b3::expire);
        assertThrows(IllegalStateException.class, b3::confirm);
        assertThrows(IllegalStateException.class, b3::cancel);
    }

    @Test
    void idempotentPostWithoutCustomerIdReturnsSameBookingAndAllowsDifferentCustomer() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID tierId = UUID.randomUUID();
        String key = "idem-" + UUID.randomUUID();
        Instant now = Instant.now();

        when(events.getPublished(eventId)).thenReturn(new EventView(
                eventId, "Festival TF-012", now.plusSeconds(7200), new BigDecimal("100.00"), 10, "PUBLISHED",
                List.of(new EventView.TierView(tierId, "VIP", new BigDecimal("199.99"), 10, 5,
                        now.minusSeconds(60), now.plusSeconds(3600)))));

        // Client 101 creates booking without sending customerId
        when(customers.eligibility(anyString())).thenReturn(new CustomerEligibilityView(101L, true, true));
        when(customers.me(anyString())).thenReturn(new CustomerView(101L));

        String body = """
                {"eventId":"%s","tierId":"%s","quantity":2,"idempotencyKey":"%s"}
                """.formatted(eventId, tierId, key);

        var clientJwt = jwt().authorities(new SimpleGrantedAuthority("ROLE_CLIENT"));

        String resp1 = mvc.perform(post("/api/v1/bookings").with(clientJwt)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.customerId").value(101))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.totalPrice").value(399.98))
                .andExpect(jsonPath("$.idempotencyKey").value(key))
                .andExpect(jsonPath("$.expiresAt").isNotEmpty())
                .andExpect(jsonPath("$.lines[0].tierId").value(tierId.toString()))
                .andExpect(jsonPath("$.lines[0].tierLabel").value("VIP"))
                .andExpect(jsonPath("$.lines[0].unitPrice").value(199.99))
                .andReturn().getResponse().getContentAsString();

        String bookingId1 = mapper.readTree(resp1).get("id").asText();

        // Repeated POST with same key for same customer -> same booking, no second seat reservation
        String resp2 = mvc.perform(post("/api/v1/bookings").with(clientJwt)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(bookingId1))
                .andReturn().getResponse().getContentAsString();
        assertEquals(bookingId1, mapper.readTree(resp2).get("id").asText());
        assertEquals(2, seatInventoryRepo.findById(eventId).orElseThrow().getReserved());

        // Same key for a DIFFERENT customer (102) -> creates a distinct booking
        when(customers.eligibility(anyString())).thenReturn(new CustomerEligibilityView(102L, true, true));
        String resp3 = mvc.perform(post("/api/v1/bookings").with(clientJwt)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.customerId").value(102))
                .andReturn().getResponse().getContentAsString();
        String bookingId2 = mapper.readTree(resp3).get("id").asText();
        assertNotEquals(bookingId1, bookingId2);
        assertEquals(4, seatInventoryRepo.findById(eventId).orElseThrow().getReserved());

        // Cross-customer read rejected (customer 101 cannot read customer 102's booking)
        mvc.perform(get("/api/v1/bookings/{id}", bookingId2).with(clientJwt))
                .andExpect(status().isNotFound());

        // GET /api/v1/bookings/me returns customer 101's booking
        mvc.perform(get("/api/v1/bookings/me").with(clientJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(bookingId1));
    }

    @Test
    void multiLineBookingCalculatesRoundedTotalAndPersistsAllSnapshots() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID standardId = UUID.randomUUID();
        UUID vipId = UUID.randomUUID();
        Instant now = Instant.now();

        when(customers.eligibility(anyString())).thenReturn(new CustomerEligibilityView(201L, true, true));
        when(events.getPublished(eventId)).thenReturn(new EventView(
                eventId, "Gala Multi-Lignes", now.plusSeconds(7200), new BigDecimal("50.00"), 20, "PUBLISHED",
                List.of(
                        new EventView.TierView(standardId, "Standard", new BigDecimal("33.33"), 10, 5, null, null),
                        new EventView.TierView(vipId, "VIP", new BigDecimal("75.50"), 10, 5, null, null))));

        String body = """
                {
                  "eventId": "%s",
                  "idempotencyKey": "multi-%s",
                  "lines": [
                    {"tierId": "%s", "quantity": 2},
                    {"tierId": "%s", "quantity": 1}
                  ]
                }
                """.formatted(eventId, UUID.randomUUID(), standardId, vipId);

        mvc.perform(post("/api/v1/bookings")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_CLIENT")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.quantity").value(3))
                .andExpect(jsonPath("$.totalPrice").value(142.16))
                .andExpect(jsonPath("$.lines.length()").value(2));
    }

    @Test
    void internalEndpointsEnforceSecurityAndStateTransitions() throws Exception {
        UUID eventId = UUID.randomUUID();
        Instant now = Instant.now();
        when(customers.eligibility(anyString())).thenReturn(new CustomerEligibilityView(301L, true, true));
        when(customers.me(anyString())).thenReturn(new CustomerView(301L));
        when(events.getPublished(eventId)).thenReturn(new EventView(
                eventId, "Concert Interne", now.plusSeconds(7200), new BigDecimal("80.00"), 5, "PUBLISHED"));

        var clientJwt = jwt().authorities(new SimpleGrantedAuthority("ROLE_CLIENT"));
        var internalJwt = jwt().authorities(new SimpleGrantedAuthority("SCOPE_booking:internal"));

        String created = mvc.perform(post("/api/v1/bookings").with(clientJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"eventId":"%s","quantity":1,"idempotencyKey":"int-%s"}
                                """.formatted(eventId, UUID.randomUUID())))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        JsonNode node = mapper.readTree(created);
        UUID bookingId = UUID.fromString(node.get("id").asText());

        // CLIENT is forbidden from internal routes
        mvc.perform(get("/internal/v1/bookings/{id}/payable", bookingId).with(clientJwt))
                .andExpect(status().isForbidden());
        mvc.perform(get("/internal/v1/bookings/{id}/confirmed", bookingId).with(clientJwt))
                .andExpect(status().isForbidden());

        // Internal caller sees payable=200 and confirmed=404 while PENDING
        mvc.perform(get("/internal/v1/bookings/{id}/payable", bookingId).with(internalJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"));
        mvc.perform(get("/internal/v1/bookings/{id}/confirmed", bookingId).with(internalJwt))
                .andExpect(status().isNotFound());

        // Confirm transition -> confirmed=200, payable=404, cancel=409
        var ticket = jwt().jwt(j -> j.claim("azp", "ticket-service"))
                .authorities(new SimpleGrantedAuthority("SCOPE_booking:internal"));
        mvc.perform(post("/internal/v1/bookings/{id}/confirm", bookingId).with(ticket))
                .andExpect(status().isForbidden());
        mvc.perform(get("/internal/v1/bookings/{id}/payable", bookingId).with(ticket))
                .andExpect(status().isForbidden());
        mvc.perform(post("/internal/v1/bookings/{id}/confirm", bookingId).with(internalJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"));
        mvc.perform(get("/internal/v1/bookings/{id}/confirmed", bookingId).with(ticket))
                .andExpect(status().isOk());
        mvc.perform(get("/internal/v1/bookings/{id}/payable", bookingId).with(internalJwt))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/bookings/{id}/cancel", bookingId).with(clientJwt))
                .andExpect(status().isConflict());

        // Create a second booking and test expire -> releases seats and rejects confirm
        String created2 = mvc.perform(post("/api/v1/bookings").with(clientJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"eventId":"%s","quantity":2,"idempotencyKey":"exp-%s"}
                                """.formatted(eventId, UUID.randomUUID())))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID bookingId2 = UUID.fromString(mapper.readTree(created2).get("id").asText());
        assertEquals(3, seatInventoryRepo.findById(eventId).orElseThrow().getReserved());

        mvc.perform(post("/internal/v1/bookings/{id}/expire", bookingId2).with(internalJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("EXPIRED"));
        assertEquals(1, seatInventoryRepo.findById(eventId).orElseThrow().getReserved());
        mvc.perform(post("/internal/v1/bookings/{id}/confirm", bookingId2).with(internalJwt))
                .andExpect(status().isConflict());
    }
}
