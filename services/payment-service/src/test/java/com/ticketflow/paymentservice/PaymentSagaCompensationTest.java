package com.ticketflow.paymentservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketflow.paymentservice.client.BookingPaymentFeignClient;
import com.ticketflow.paymentservice.client.CustomerIdentityFeignClient;
import com.ticketflow.paymentservice.entities.PaymentAttempt;
import com.ticketflow.paymentservice.entities.PaymentOutboxEvent;
import com.ticketflow.paymentservice.entities.Refund;
import com.ticketflow.paymentservice.entities.RefundStatus;
import com.ticketflow.paymentservice.repos.PaymentOutboxRepo;
import com.ticketflow.paymentservice.repos.PaymentRepo;
import com.ticketflow.paymentservice.repos.ProcessedSagaEventRepo;
import com.ticketflow.paymentservice.repos.RefundRepo;
import com.ticketflow.paymentservice.repos.WebhookDeliveryRepo;
import com.ticketflow.paymentservice.service.PaymentService;
import java.math.BigDecimal;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PaymentSagaCompensationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    PaymentService paymentService;

    @Autowired
    PaymentRepo paymentRepo;

    @Autowired
    RefundRepo refundRepo;

    @Autowired
    PaymentOutboxRepo outboxRepo;

    @Autowired
    WebhookDeliveryRepo webhookDeliveryRepo;

    @Autowired
    ProcessedSagaEventRepo processedSagaEventRepo;

    @Autowired
    JsonMapper jsonMapper;

    @MockitoBean
    BookingPaymentFeignClient bookingClient;

    @MockitoBean
    CustomerIdentityFeignClient customerClient;

    @MockitoBean
    KafkaTemplate<String, String> kafkaTemplate;

    @BeforeEach
    void setUp() {
        refundRepo.deleteAll();
        outboxRepo.deleteAll();
        webhookDeliveryRepo.deleteAll();
        processedSagaEventRepo.deleteAll();
        paymentRepo.deleteAll();
    }

    private PaymentAttempt persistSucceededPayment(UUID bookingId) {
        PaymentAttempt attempt = new PaymentAttempt(
                bookingId,
                501L,
                new BigDecimal("120.00"),
                "EUR",
                "pay-idem-" + bookingId);
        attempt.markSucceeded("sim-ref-" + bookingId);
        return paymentRepo.saveAndFlush(attempt);
    }

    @Test
    void internalRefundRejectsClientRoleWith403Forbidden() throws Exception {
        PaymentAttempt attempt = persistSucceededPayment(UUID.randomUUID());

        mvc.perform(post("/internal/v1/payments/{id}/refund", attempt.getId())
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_CLIENT")))
                        .header("Idempotency-Key", "refund-client-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"User request\"}"))
                .andExpect(status().isForbidden());

        assertThat(refundRepo.count()).isZero();
        assertThat(outboxRepo.count()).isZero();
    }

    @Test
    void internalRefundWithInternalScopeSucceedsAndPersistsRefundAndOutboxAtomically() throws Exception {
        UUID bookingId = UUID.randomUUID();
        PaymentAttempt attempt = persistSucceededPayment(bookingId);

        String responseBody = mvc.perform(post("/internal/v1/payments/{id}/refund", attempt.getId())
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_payment:internal")))
                        .header("Idempotency-Key", "refund-scope-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Booking cancelled\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentAttemptId").value(attempt.getId().toString()))
                .andExpect(jsonPath("$.amount").value(120.00))
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.reason").value("Booking cancelled"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        UUID refundId = UUID.fromString(jsonMapper.readTree(responseBody).get("id").asString());

        List<Refund> refunds = refundRepo.findAll();
        assertThat(refunds).hasSize(1);
        assertThat(refunds.get(0).getId()).isEqualTo(refundId);
        assertThat(refunds.get(0).getStatus()).isEqualTo(RefundStatus.SUCCEEDED);

        List<PaymentOutboxEvent> outboxEvents = outboxRepo.findAll();
        assertThat(outboxEvents).hasSize(1);
        PaymentOutboxEvent outboxEvent = outboxEvents.get(0);
        assertThat(outboxEvent.getEventType()).isEqualTo("PaymentRefunded");
        assertThat(outboxEvent.getAggregateId()).isEqualTo(attempt.getId());

        JsonNode payload = jsonMapper.readTree(outboxEvent.getPayloadJson());
        assertThat(payload.get("refundId").asString()).isEqualTo(refundId.toString());
        assertThat(payload.get("paymentId").asString()).isEqualTo(attempt.getId().toString());
        assertThat(payload.get("bookingId").asString()).isEqualTo(bookingId.toString());
    }

    @Test
    void internalRefundWithSameIdempotencyKeyReturnsSameRefundWithoutDuplicates() throws Exception {
        PaymentAttempt attempt = persistSucceededPayment(UUID.randomUUID());

        String resp1 = mvc.perform(post("/internal/v1/payments/{id}/refund", attempt.getId())
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                        .header("Idempotency-Key", "refund-idem-42")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Saga compensation\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        String resp2 = mvc.perform(post("/internal/v1/payments/{id}/refund", attempt.getId())
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                        .header("Idempotency-Key", "refund-idem-42")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Saga compensation\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        String refundId1 = jsonMapper.readTree(resp1).get("id").asString();
        String refundId2 = jsonMapper.readTree(resp2).get("id").asString();

        assertThat(refundId2).isEqualTo(refundId1);
        assertThat(refundRepo.count()).isEqualTo(1);
        assertThat(outboxRepo.count()).isEqualTo(1);
    }

    @Test
    void internalRefundOnPendingOrFailedPaymentReturns409Conflict() throws Exception {
        PaymentAttempt pendingAttempt = paymentRepo.saveAndFlush(new PaymentAttempt(
                UUID.randomUUID(), 501L, new BigDecimal("50.00"), "EUR", "pending-key-1"));

        PaymentAttempt failedAttempt = new PaymentAttempt(
                UUID.randomUUID(), 501L, new BigDecimal("50.00"), "EUR", "failed-key-1");
        failedAttempt.markFailed("sim-fail-1", "CARD_DECLINED");
        failedAttempt = paymentRepo.saveAndFlush(failedAttempt);

        mvc.perform(post("/internal/v1/payments/{id}/refund", pendingAttempt.getId())
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_payment:internal")))
                        .header("Idempotency-Key", "refund-pending-1"))
                .andExpect(status().isConflict());

        mvc.perform(post("/internal/v1/payments/{id}/refund", failedAttempt.getId())
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_payment:internal")))
                        .header("Idempotency-Key", "refund-failed-1"))
                .andExpect(status().isConflict());

        assertThat(refundRepo.count()).isZero();
        assertThat(outboxRepo.count()).isZero();
    }

    @Test
    void handleBookingCompensationEventTriggersRefundOnceAndDeduplicatesRedelivery() {
        UUID bookingId = UUID.randomUUID();
        PaymentAttempt attempt = persistSucceededPayment(bookingId);
        UUID eventId = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();

        boolean firstDelivery = paymentService.handleBookingCompensationEvent(
                eventId, "BookingCancelled", bookingId, correlationId);
        assertThat(firstDelivery).isTrue();
        assertThat(processedSagaEventRepo.existsById(eventId)).isTrue();
        assertThat(refundRepo.count()).isEqualTo(1);
        assertThat(outboxRepo.count()).isEqualTo(1);

        PaymentOutboxEvent outboxEvent = outboxRepo.findAll().get(0);
        assertThat(outboxEvent.getEventType()).isEqualTo("PaymentRefunded");
        assertThat(outboxEvent.getAggregateId()).isEqualTo(attempt.getId());
        assertThat(outboxEvent.getCorrelationId()).isEqualTo(correlationId);

        boolean secondDelivery = paymentService.handleBookingCompensationEvent(
                eventId, "BookingCancelled", bookingId, correlationId);
        assertThat(secondDelivery).isFalse();
        assertThat(refundRepo.count()).isEqualTo(1);
        assertThat(outboxRepo.count()).isEqualTo(1);
    }
}
