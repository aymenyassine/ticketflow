package com.example.booking_service;

import com.example.booking_service.client.CustomerFeignClient;
import com.example.booking_service.client.EventCatalogueFeignClient;
import com.example.booking_service.client.dto.CustomerEligibilityView;
import com.example.booking_service.client.dto.CustomerView;
import com.example.booking_service.client.dto.EventView;
import com.example.booking_service.entities.Booking;
import com.example.booking_service.repos.BookingRepo;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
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

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BookingControllerContractTest {
    @Autowired MockMvc mvc;
    @Autowired BookingRepo bookingRepo;
    @MockitoBean CustomerFeignClient customers;
    @MockitoBean EventCatalogueFeignClient events;

    @Test void createBookingResponse() throws Exception {
        UUID eventId = UUID.randomUUID();
        when(customers.eligibility(anyString())).thenReturn(new CustomerEligibilityView(42L, true, true));
        when(events.getPublished(eventId)).thenReturn(new EventView(eventId, "Concert",
                Instant.now().plusSeconds(3600), new BigDecimal("75.50"), 10, "PUBLISHED"));
        var response = mvc.perform(post("/api/v1/bookings")
                .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_CLIENT")))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"customerId":42,"eventId":"%s","quantity":2}
                        """.formatted(eventId)))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn().getResponse();
        Files.write(Path.of("target/booking-contract-response.json"), response.getContentAsByteArray());
    }

    @Test void onlyOwnerOrAdminCanCheckAnActiveObligation() throws Exception {
        long customerId = 43L;
        var booking = bookingRepo.saveAndFlush(new Booking(customerId, UUID.randomUUID(), "Concert",
                1, BigDecimal.TEN));
        var owner = jwt().authorities(new SimpleGrantedAuthority("ROLE_CLIENT"),
                new SimpleGrantedAuthority("SCOPE_customer:self"));
        var clientWithoutScope = jwt().authorities(new SimpleGrantedAuthority("ROLE_CLIENT"));
        var admin = jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
        String route = "/internal/v1/bookings/customers/{customerId}/obligations";
        when(customers.me(anyString())).thenReturn(new CustomerView(customerId));
        mvc.perform(get(route, customerId).with(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(true));
        mvc.perform(get(route, 44L).with(owner)).andExpect(status().isNotFound());
        mvc.perform(get(route, customerId).with(clientWithoutScope)).andExpect(status().isForbidden());
        booking.cancel();
        bookingRepo.saveAndFlush(booking);
        mvc.perform(get(route, customerId).with(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));
    }
}
