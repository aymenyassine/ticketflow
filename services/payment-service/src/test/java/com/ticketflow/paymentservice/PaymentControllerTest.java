package com.ticketflow.paymentservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketflow.paymentservice.client.BookingPaymentFeignClient;
import com.ticketflow.paymentservice.client.CustomerIdentityFeignClient;
import com.ticketflow.paymentservice.client.CustomerView;
import com.ticketflow.paymentservice.client.PayableBookingView;
import com.ticketflow.paymentservice.entities.PaymentOutboxEvent;
import com.ticketflow.paymentservice.repos.PaymentOutboxRepo;
import com.ticketflow.paymentservice.repos.PaymentRepo;
import com.ticketflow.paymentservice.repos.WebhookDeliveryRepo;
import feign.FeignException;
import feign.Request;
import feign.RequestTemplate;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PaymentControllerTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    PaymentRepo paymentRepo;

    @Autowired
    com.ticketflow.paymentservice.repos.RefundRepo refundRepo;

    @Autowired
    PaymentOutboxRepo outboxRepo;

    @Autowired
    WebhookDeliveryRepo webhookDeliveryRepo;

    @Autowired
    JsonMapper jsonMapper;

    @MockitoBean
    BookingPaymentFeignClient bookingClient;

    @MockitoBean
    CustomerIdentityFeignClient customerClient;

    @MockitoBean
    KafkaTemplate<String, String> kafkaTemplate;

    private static final Long CUSTOMER_ID = 101L;
    private static final Long OTHER_CUSTOMER_ID = 202L;

    @BeforeEach
    void setUp() {
        refundRepo.deleteAll();
        outboxRepo.deleteAll();
        webhookDeliveryRepo.deleteAll();
        paymentRepo.deleteAll();
    }

    private static JwtRequestPostProcessor clientJwt() {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_CLIENT"));
    }

    private static PayableBookingView payableBooking(UUID bookingId, Long customerId, BigDecimal totalPrice, String status, Instant expiresAt) {
        return new PayableBookingView(
                bookingId,
                customerId,
                UUID.randomUUID(),
                "TicketFlow Live Concert",
                2,
                totalPrice,
                status,
                Instant.now().minusSeconds(60),
                expiresAt,
                "booking-idem-" + bookingId);
    }

    @Test
    void simulatedSuccessUsesBookingTotalPriceAndPersistsPaymentSucceededOutboxEvent() throws Exception {
        UUID bookingId = UUID.randomUUID();
        BigDecimal bookingTotal = new BigDecimal("149.50");
        when(customerClient.me(anyString())).thenReturn(new CustomerView(CUSTOMER_ID));
        when(bookingClient.getPayable(eq(bookingId), anyString()))
                .thenReturn(payableBooking(bookingId, CUSTOMER_ID, bookingTotal, "PENDING", Instant.now().plusSeconds(600)));

        String body = """
                {"bookingId":"%s","idempotencyKey":"pay-success-1"}
                """.formatted(bookingId);

        String responseBody = mvc.perform(post("/api/v1/payments/attempts")
                        .with(clientJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.bookingId").value(bookingId.toString()))
                .andExpect(jsonPath("$.customerId").value(CUSTOMER_ID))
                .andExpect(jsonPath("$.amount").value(149.50))
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.providerReference").isNotEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();

        UUID paymentId = UUID.fromString(jsonMapper.readTree(responseBody).get("id").asString());
        List<PaymentOutboxEvent> outboxEvents = outboxRepo.findAll();
        assertThat(outboxEvents).hasSize(1);
        PaymentOutboxEvent event = outboxEvents.get(0);
        assertThat(event.getEventType()).isEqualTo("PaymentSucceeded");
        assertThat(event.getVersion()).isEqualTo(1);
        assertThat(event.getAggregateId()).isEqualTo(paymentId);
        assertThat(event.getSentAt()).isNull();

        JsonNode payload = jsonMapper.readTree(event.getPayloadJson());
        assertThat(payload.get("paymentId").asString()).isEqualTo(paymentId.toString());
        assertThat(payload.get("bookingId").asString()).isEqualTo(bookingId.toString());
    }

    @Test
    void simulatedFailurePersistsFailedAttemptAndPaymentFailedOutboxEvent() throws Exception {
        UUID bookingId = UUID.randomUUID();
        when(customerClient.me(anyString())).thenReturn(new CustomerView(CUSTOMER_ID));
        when(bookingClient.getPayable(eq(bookingId), anyString()))
                .thenReturn(payableBooking(bookingId, CUSTOMER_ID, new BigDecimal("80.00"), "PENDING", Instant.now().plusSeconds(600)));

        String body = """
                {"bookingId":"%s","idempotencyKey":"pay-fail-1","simulatedOutcome":"FAILED"}
                """.formatted(bookingId);

        String responseBody = mvc.perform(post("/api/v1/payments/attempts")
                        .with(clientJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.failureReason").isNotEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();

        UUID paymentId = UUID.fromString(jsonMapper.readTree(responseBody).get("id").asString());
        List<PaymentOutboxEvent> outboxEvents = outboxRepo.findAll();
        assertThat(outboxEvents).hasSize(1);
        PaymentOutboxEvent event = outboxEvents.get(0);
        assertThat(event.getEventType()).isEqualTo("PaymentFailed");
        assertThat(event.getAggregateId()).isEqualTo(paymentId);

        JsonNode payload = jsonMapper.readTree(event.getPayloadJson());
        assertThat(payload.get("paymentId").asString()).isEqualTo(paymentId.toString());
        assertThat(payload.get("bookingId").asString()).isEqualTo(bookingId.toString());
    }

    @Test
    void idempotentDoublePostReturnsSamePaymentCallsBookingOnceAndPersistsSingleOutboxEvent() throws Exception {
        UUID bookingId = UUID.randomUUID();
        when(customerClient.me(anyString())).thenReturn(new CustomerView(CUSTOMER_ID));
        when(bookingClient.getPayable(eq(bookingId), anyString()))
                .thenReturn(payableBooking(bookingId, CUSTOMER_ID, new BigDecimal("55.00"), "PENDING", Instant.now().plusSeconds(600)));

        String body = """
                {"bookingId":"%s","idempotencyKey":"idem-key-42"}
                """.formatted(bookingId);

        String resp1 = mvc.perform(post("/api/v1/payments/attempts")
                        .with(clientJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();

        String resp2 = mvc.perform(post("/api/v1/payments/attempts")
                        .with(clientJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();

        String paymentId1 = jsonMapper.readTree(resp1).get("id").asString();
        String paymentId2 = jsonMapper.readTree(resp2).get("id").asString();

        assertThat(paymentId2).isEqualTo(paymentId1);
        verify(bookingClient, times(1)).getPayable(eq(bookingId), anyString());
        assertThat(outboxRepo.count()).isEqualTo(1);
        assertThat(paymentRepo.count()).isEqualTo(1);
    }

    @Test
    void expiredBookingReturns409Conflict() throws Exception {
        UUID bookingId = UUID.randomUUID();
        when(customerClient.me(anyString())).thenReturn(new CustomerView(CUSTOMER_ID));
        when(bookingClient.getPayable(eq(bookingId), anyString()))
                .thenReturn(payableBooking(bookingId, CUSTOMER_ID, new BigDecimal("50.00"), "PENDING", Instant.now().minusSeconds(10)));

        String body = """
                {"bookingId":"%s","idempotencyKey":"expired-booking-1"}
                """.formatted(bookingId);

        mvc.perform(post("/api/v1/payments/attempts")
                        .with(clientJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict());

        assertThat(paymentRepo.count()).isZero();
        assertThat(outboxRepo.count()).isZero();
    }

    @Test
    void nonPendingBookingReturns409Conflict() throws Exception {
        UUID bookingId = UUID.randomUUID();
        when(customerClient.me(anyString())).thenReturn(new CustomerView(CUSTOMER_ID));
        when(bookingClient.getPayable(eq(bookingId), anyString()))
                .thenReturn(payableBooking(bookingId, CUSTOMER_ID, new BigDecimal("50.00"), "CONFIRMED", Instant.now().plusSeconds(600)));

        String body = """
                {"bookingId":"%s","idempotencyKey":"non-pending-1"}
                """.formatted(bookingId);

        mvc.perform(post("/api/v1/payments/attempts")
                        .with(clientJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict());

        assertThat(paymentRepo.count()).isZero();
        assertThat(outboxRepo.count()).isZero();
    }

    @Test
    void bookingOwnedByDifferentCustomerReturns404NotFound() throws Exception {
        UUID bookingId = UUID.randomUUID();
        when(customerClient.me(anyString())).thenReturn(new CustomerView(CUSTOMER_ID));
        when(bookingClient.getPayable(eq(bookingId), anyString()))
                .thenReturn(payableBooking(bookingId, OTHER_CUSTOMER_ID, new BigDecimal("50.00"), "PENDING", Instant.now().plusSeconds(600)));

        String body = """
                {"bookingId":"%s","idempotencyKey":"wrong-customer-1"}
                """.formatted(bookingId);

        mvc.perform(post("/api/v1/payments/attempts")
                        .with(clientJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNotFound());

        assertThat(paymentRepo.count()).isZero();
    }

    @Test
    void crossCustomerGetAttemptReturns404NotFound() throws Exception {
        UUID bookingId = UUID.randomUUID();
        when(customerClient.me(anyString())).thenReturn(new CustomerView(CUSTOMER_ID));
        when(bookingClient.getPayable(eq(bookingId), anyString()))
                .thenReturn(payableBooking(bookingId, CUSTOMER_ID, new BigDecimal("60.00"), "PENDING", Instant.now().plusSeconds(600)));

        String body = """
                {"bookingId":"%s","idempotencyKey":"cross-get-1"}
                """.formatted(bookingId);

        String created = mvc.perform(post("/api/v1/payments/attempts")
                        .with(clientJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();

        String paymentId = jsonMapper.readTree(created).get("id").asString();

        // Owner can retrieve their own attempt
        mvc.perform(get("/api/v1/payments/attempts/{id}", paymentId).with(clientJwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(paymentId));

        // Different customer gets 404
        when(customerClient.me(anyString())).thenReturn(new CustomerView(OTHER_CUSTOMER_ID));
        mvc.perform(get("/api/v1/payments/attempts/{id}", paymentId).with(clientJwt()))
                .andExpect(status().isNotFound());
    }

    @Test
    void bookingServiceUnavailableReturns503() throws Exception {
        UUID bookingId = UUID.randomUUID();
        when(customerClient.me(anyString())).thenReturn(new CustomerView(CUSTOMER_ID));

        Request dummyRequest = Request.create(
                Request.HttpMethod.GET,
                "http://booking-service/api/v1/bookings/" + bookingId + "/payable",
                Collections.emptyMap(),
                null,
                StandardCharsets.UTF_8,
                new RequestTemplate());
        when(bookingClient.getPayable(eq(bookingId), anyString()))
                .thenThrow(new FeignException.ServiceUnavailable("Booking down", dummyRequest, null, null));

        String body = """
                {"bookingId":"%s","idempotencyKey":"booking-down-1"}
                """.formatted(bookingId);

        mvc.perform(post("/api/v1/payments/attempts")
                        .with(clientJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void unauthenticatedRequestReturns401() throws Exception {
        String body = """
                {"bookingId":"%s","idempotencyKey":"unauth-1"}
                """.formatted(UUID.randomUUID());

        mvc.perform(post("/api/v1/payments/attempts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void nonClientRoleReturns403Forbidden() throws Exception {
        String body = """
                {"bookingId":"%s","idempotencyKey":"admin-role-1"}
                """.formatted(UUID.randomUUID());

        mvc.perform(post("/api/v1/payments/attempts")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());
    }
}
