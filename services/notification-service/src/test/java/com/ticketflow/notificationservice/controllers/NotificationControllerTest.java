package com.ticketflow.notificationservice.controllers;

import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketflow.notificationservice.client.CustomerIdentityView;
import com.ticketflow.notificationservice.client.CustomerRecipientFeignClient;
import com.ticketflow.notificationservice.entities.NotificationChannel;
import com.ticketflow.notificationservice.entities.NotificationPurpose;
import com.ticketflow.notificationservice.entities.NotificationRequest;
import com.ticketflow.notificationservice.repos.DeliveryAttemptRepo;
import com.ticketflow.notificationservice.repos.NotificationRepo;
import feign.Request;
import feign.RequestTemplate;
import feign.RetryableException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class NotificationControllerTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    NotificationRepo notificationRepo;

    @Autowired
    DeliveryAttemptRepo attemptRepo;

    @MockitoBean
    CustomerRecipientFeignClient customerClient;

    @MockitoBean
    KafkaTemplate<String, String> kafkaTemplate;

    @BeforeEach
    void setUp() {
        attemptRepo.deleteAll();
        notificationRepo.deleteAll();
    }

    @Test
    void rejectsUnauthenticatedRequests() throws Exception {
        mvc.perform(get("/api/v1/notifications/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsAuthenticatedRequestsWithoutClientRole() throws Exception {
        mvc.perform(get("/api/v1/notifications/me")
                        .with(jwt().jwt(token -> token.subject("sub-101").tokenValue("no-role-token"))
                                .authorities(new SimpleGrantedAuthority("ROLE_GUEST"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void returnsOnlyCurrentCustomerNotificationsAndForwardsBearerToken() throws Exception {
        Long myId = 101L;
        Long otherId = 202L;
        UUID myEventId = UUID.randomUUID();
        UUID myCorrelationId = UUID.randomUUID();

        NotificationRequest mine = new NotificationRequest(
                myEventId,
                "BookingConfirmed",
                myId,
                NotificationChannel.IN_APP,
                NotificationPurpose.TRANSACTIONAL,
                myCorrelationId,
                "Booking confirmed",
                "Event BookingConfirmed",
                Instant.now());
        mine.markSent(Instant.now());
        notificationRepo.save(mine);

        NotificationRequest other = new NotificationRequest(
                UUID.randomUUID(),
                "BookingConfirmed",
                otherId,
                NotificationChannel.IN_APP,
                NotificationPurpose.TRANSACTIONAL,
                UUID.randomUUID(),
                "Booking confirmed",
                "Event BookingConfirmed",
                Instant.now());
        notificationRepo.save(other);

        when(customerClient.currentCustomer("Bearer test-jwt-token"))
                .thenReturn(new CustomerIdentityView(myId));

        mvc.perform(get("/api/v1/notifications/me")
                        .with(jwt().jwt(token -> token.subject("sub-101").tokenValue("test-jwt-token"))
                                .authorities(new SimpleGrantedAuthority("ROLE_CLIENT"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].eventId").value(myEventId.toString()))
                .andExpect(jsonPath("$[0].correlationId").value(myCorrelationId.toString()))
                .andExpect(jsonPath("$[0].status").value("SENT"));

        verify(customerClient).currentCustomer("Bearer test-jwt-token");
    }

    @Test
    void returns503ProblemDetailWhenCustomerServiceIsUnavailable() throws Exception {
        Request request = Request.create(
                Request.HttpMethod.GET,
                "/internal/v1/customers/me",
                Collections.emptyMap(),
                null,
                StandardCharsets.UTF_8,
                new RequestTemplate());
        when(customerClient.currentCustomer(anyString()))
                .thenThrow(new RetryableException(503, "unavailable", Request.HttpMethod.GET, (Long) null, request));

        mvc.perform(get("/api/v1/notifications/me")
                        .with(jwt().jwt(token -> token.subject("sub-101").tokenValue("test-jwt-token"))
                                .authorities(new SimpleGrantedAuthority("ROLE_CLIENT"))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(503));
    }
}
