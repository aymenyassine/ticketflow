package com.ticketflow.paymentservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketflow.paymentservice.client.BookingPaymentFeignClient;
import com.ticketflow.paymentservice.client.CustomerIdentityFeignClient;
import com.ticketflow.paymentservice.client.CustomerView;
import com.ticketflow.paymentservice.client.PayableBookingView;
import com.ticketflow.paymentservice.entities.PaymentAttempt;
import com.ticketflow.paymentservice.entities.PaymentOutboxEvent;
import com.ticketflow.paymentservice.entities.PaymentStatus;
import com.ticketflow.paymentservice.repos.PaymentOutboxRepo;
import com.ticketflow.paymentservice.repos.PaymentRepo;
import com.ticketflow.paymentservice.repos.WebhookDeliveryRepo;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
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
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PaymentWebhookControllerTest {

    private static final String TEST_WEBHOOK_SECRET = "test-webhook-secret";
    private static final Long CUSTOMER_ID = 301L;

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

    @BeforeEach
    void setUp() {
        refundRepo.deleteAll();
        outboxRepo.deleteAll();
        webhookDeliveryRepo.deleteAll();
        paymentRepo.deleteAll();
    }

    private UUID createPendingAttempt() throws Exception {
        UUID bookingId = UUID.randomUUID();
        when(customerClient.me(anyString())).thenReturn(new CustomerView(CUSTOMER_ID));
        when(bookingClient.getPayable(eq(bookingId), anyString())).thenReturn(new PayableBookingView(
                bookingId,
                CUSTOMER_ID,
                UUID.randomUUID(),
                "Webhook Concert",
                1,
                new BigDecimal("75.00"),
                "PENDING",
                Instant.now().minusSeconds(30),
                Instant.now().plusSeconds(600),
                "booking-idem-" + bookingId));

        String requestBody = """
                {"bookingId":"%s","idempotencyKey":"pending-idem-%s","simulatedOutcome":"PENDING"}
                """.formatted(bookingId, bookingId);

        String resp = mvc.perform(post("/api/v1/payments/attempts")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_CLIENT")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(outboxRepo.count()).isZero();
        return UUID.fromString(jsonMapper.readTree(resp).get("id").asString());
    }

    private static String signHmacSha256(long timestamp, String rawBody) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(TEST_WEBHOOK_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] digest = mac.doFinal((timestamp + "." + rawBody).getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest);
    }

    @Test
    void validWebhookTransitionsPendingToSucceededAndPersistsOutboxEvent() throws Exception {
        UUID paymentId = createPendingAttempt();
        long timestamp = Instant.now().getEpochSecond();
        String webhookBody = """
                {"providerEventId":"evt-001","paymentId":"%s","status":"SUCCEEDED"}
                """.formatted(paymentId);

        mvc.perform(post("/api/v1/payments/webhooks/provider")
                        .header("X-Webhook-Timestamp", String.valueOf(timestamp))
                        .header("X-Webhook-Signature", signHmacSha256(timestamp, webhookBody))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody))
                .andExpect(status().isNoContent());

        PaymentAttempt updated = paymentRepo.findById(paymentId).orElseThrow();
        assertThat(updated.getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);

        List<PaymentOutboxEvent> events = outboxRepo.findAll();
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getEventType()).isEqualTo("PaymentSucceeded");
        assertThat(events.get(0).getAggregateId()).isEqualTo(paymentId);
    }

    @Test
    void replayedIdenticalWebhookReturns204WithoutDuplicateOutboxEvent() throws Exception {
        UUID paymentId = createPendingAttempt();
        long timestamp = Instant.now().getEpochSecond();
        String webhookBody = """
                {"providerEventId":"evt-replay-1","paymentId":"%s","status":"SUCCEEDED"}
                """.formatted(paymentId);
        String signature = signHmacSha256(timestamp, webhookBody);

        mvc.perform(post("/api/v1/payments/webhooks/provider")
                        .header("X-Webhook-Timestamp", String.valueOf(timestamp))
                        .header("X-Webhook-Signature", signature)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody))
                .andExpect(status().isNoContent());

        mvc.perform(post("/api/v1/payments/webhooks/provider")
                        .header("X-Webhook-Timestamp", String.valueOf(timestamp))
                        .header("X-Webhook-Signature", signature)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody))
                .andExpect(status().isNoContent());

        assertThat(outboxRepo.count()).isEqualTo(1);
    }

    @Test
    void sameProviderEventIdWithDifferentPayloadReturns409Conflict() throws Exception {
        UUID paymentId = createPendingAttempt();
        long timestamp = Instant.now().getEpochSecond();

        String body1 = """
                {"providerEventId":"evt-conflict-payload","paymentId":"%s","status":"SUCCEEDED"}
                """.formatted(paymentId);
        mvc.perform(post("/api/v1/payments/webhooks/provider")
                        .header("X-Webhook-Timestamp", String.valueOf(timestamp))
                        .header("X-Webhook-Signature", signHmacSha256(timestamp, body1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body1))
                .andExpect(status().isNoContent());

        String body2 = """
                {"providerEventId":"evt-conflict-payload","paymentId":"%s","status":"FAILED"}
                """.formatted(paymentId);
        mvc.perform(post("/api/v1/payments/webhooks/provider")
                        .header("X-Webhook-Timestamp", String.valueOf(timestamp))
                        .header("X-Webhook-Signature", signHmacSha256(timestamp, body2))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body2))
                .andExpect(status().isConflict());
    }

    @Test
    void conflictingTerminalTransitionReturns409Conflict() throws Exception {
        UUID paymentId = createPendingAttempt();
        long timestamp = Instant.now().getEpochSecond();

        String succeededBody = """
                {"providerEventId":"evt-succ-1","paymentId":"%s","status":"SUCCEEDED"}
                """.formatted(paymentId);
        mvc.perform(post("/api/v1/payments/webhooks/provider")
                        .header("X-Webhook-Timestamp", String.valueOf(timestamp))
                        .header("X-Webhook-Signature", signHmacSha256(timestamp, succeededBody))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(succeededBody))
                .andExpect(status().isNoContent());

        String failedBody = """
                {"providerEventId":"evt-fail-2","paymentId":"%s","status":"FAILED"}
                """.formatted(paymentId);
        mvc.perform(post("/api/v1/payments/webhooks/provider")
                        .header("X-Webhook-Timestamp", String.valueOf(timestamp))
                        .header("X-Webhook-Signature", signHmacSha256(timestamp, failedBody))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(failedBody))
                .andExpect(status().isConflict());

        assertThat(paymentRepo.findById(paymentId).orElseThrow().getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(outboxRepo.count()).isEqualTo(1);
    }

    @Test
    void invalidHmacSignatureReturns401Unauthorized() throws Exception {
        UUID paymentId = createPendingAttempt();
        long timestamp = Instant.now().getEpochSecond();
        String webhookBody = """
                {"providerEventId":"evt-bad-sig","paymentId":"%s","status":"SUCCEEDED"}
                """.formatted(paymentId);

        mvc.perform(post("/api/v1/payments/webhooks/provider")
                        .header("X-Webhook-Timestamp", String.valueOf(timestamp))
                        .header("X-Webhook-Signature", "0000000000000000000000000000000000000000000000000000000000000000")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody))
                .andExpect(status().isUnauthorized());

        assertThat(paymentRepo.findById(paymentId).orElseThrow().getStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(outboxRepo.count()).isZero();
    }

    @Test
    void staleTimestampReturns401Unauthorized() throws Exception {
        UUID paymentId = createPendingAttempt();
        long staleTimestamp = Instant.now().getEpochSecond() - 600;
        String webhookBody = """
                {"providerEventId":"evt-stale","paymentId":"%s","status":"SUCCEEDED"}
                """.formatted(paymentId);

        mvc.perform(post("/api/v1/payments/webhooks/provider")
                        .header("X-Webhook-Timestamp", String.valueOf(staleTimestamp))
                        .header("X-Webhook-Signature", signHmacSha256(staleTimestamp, webhookBody))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody))
                .andExpect(status().isUnauthorized());

        assertThat(paymentRepo.findById(paymentId).orElseThrow().getStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(outboxRepo.count()).isZero();
    }
}
