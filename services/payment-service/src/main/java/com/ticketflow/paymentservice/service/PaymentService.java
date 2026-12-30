package com.ticketflow.paymentservice.service;

import com.ticketflow.paymentservice.client.BookingPaymentFeignClient;
import com.ticketflow.paymentservice.client.PayableBookingView;
import com.ticketflow.paymentservice.dto.CreatePaymentAttemptRequest;
import com.ticketflow.paymentservice.dto.PaymentAttemptResponse;
import com.ticketflow.paymentservice.dto.RefundResponse;
import com.ticketflow.paymentservice.dto.WebhookProviderPayload;
import com.ticketflow.paymentservice.entities.PaymentAttempt;
import com.ticketflow.paymentservice.entities.PaymentOutboxEvent;
import com.ticketflow.paymentservice.entities.PaymentStatus;
import com.ticketflow.paymentservice.entities.Refund;
import com.ticketflow.paymentservice.entities.RefundStatus;
import com.ticketflow.paymentservice.entities.WebhookDelivery;
import com.ticketflow.paymentservice.events.PaymentFailedEvent;
import com.ticketflow.paymentservice.events.PaymentRefundedEvent;
import com.ticketflow.paymentservice.events.PaymentSucceededEvent;
import com.ticketflow.paymentservice.exceptions.BusinessRuleException;
import com.ticketflow.paymentservice.exceptions.ResourceNotFoundException;
import com.ticketflow.paymentservice.provider.PaymentProvider;
import com.ticketflow.paymentservice.repos.PaymentOutboxRepo;
import com.ticketflow.paymentservice.repos.PaymentRepo;
import com.ticketflow.paymentservice.repos.RefundRepo;
import com.ticketflow.paymentservice.repos.WebhookDeliveryRepo;
import feign.FeignException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Service
public class PaymentService {

    private static final int EVENT_VERSION = 1;
    private static final String EVENT_PAYMENT_SUCCEEDED = "PaymentSucceeded";
    private static final String EVENT_PAYMENT_FAILED = "PaymentFailed";
    private static final String EVENT_PAYMENT_REFUNDED = "PaymentRefunded";
    private static final HexFormat LOWER_HEX = HexFormat.of();

    private final PaymentRepo paymentRepo;
    private final RefundRepo refundRepo;
    private final ProcessedSagaEventClaim sagaClaim;
    private final WebhookDeliveryRepo webhookDeliveryRepo;
    private final PaymentOutboxRepo outboxRepo;
    private final BookingPaymentFeignClient bookingClient;
    private final PaymentProvider paymentProvider;
    private final WebhookSignatureVerifier webhookSignatureVerifier;
    private final JsonMapper json;
    private final String defaultCurrency;

    public PaymentService(
            PaymentRepo paymentRepo,
            RefundRepo refundRepo,
            ProcessedSagaEventClaim sagaClaim,
            WebhookDeliveryRepo webhookDeliveryRepo,
            PaymentOutboxRepo outboxRepo,
            BookingPaymentFeignClient bookingClient,
            PaymentProvider paymentProvider,
            WebhookSignatureVerifier webhookSignatureVerifier,
            JsonMapper json,
            @Value("${ticketflow.payment.default-currency:EUR}") String defaultCurrency) {
        this.paymentRepo = paymentRepo;
        this.refundRepo = refundRepo;
        this.sagaClaim = sagaClaim;
        this.webhookDeliveryRepo = webhookDeliveryRepo;
        this.outboxRepo = outboxRepo;
        this.bookingClient = bookingClient;
        this.paymentProvider = paymentProvider;
        this.webhookSignatureVerifier = webhookSignatureVerifier;
        this.json = json;
        this.defaultCurrency = defaultCurrency;
    }

    @Transactional
    public PaymentAttemptResponse createAttempt(
            CreatePaymentAttemptRequest request,
            Long ownerId,
            String bearerToken,
            String headerIdempotencyKey,
            UUID correlationId) {
        String effectiveKey = resolveIdempotencyKey(request.idempotencyKey(), headerIdempotencyKey);
        if (effectiveKey != null) {
            Optional<PaymentAttempt> existing =
                    paymentRepo.findByBookingIdAndIdempotencyKey(request.bookingId(), effectiveKey);
            if (existing.isPresent()) {
                PaymentAttempt found = existing.get();
                if (!found.getCustomerId().equals(ownerId)) {
                    throw new ResourceNotFoundException("PaymentAttempt", found.getId());
                }
                return PaymentAttemptResponse.from(found);
            }
        }

        PayableBookingView booking = fetchPayableBooking(request.bookingId(), bearerToken);
        if (booking == null || booking.customerId() == null || !booking.customerId().equals(ownerId)) {
            throw new ResourceNotFoundException("Booking", request.bookingId());
        }
        if (booking.status() == null || !"PENDING".equalsIgnoreCase(booking.status())) {
            throw new BusinessRuleException("Booking is not in PENDING status");
        }
        if (booking.totalPrice() == null || booking.totalPrice().compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessRuleException("Booking totalPrice is invalid");
        }
        if (booking.expiresAt() != null && !booking.expiresAt().isAfter(Instant.now())) {
            throw new BusinessRuleException("Booking has expired");
        }

        PaymentAttempt attempt = paymentRepo.save(
                new PaymentAttempt(booking.id(), ownerId, booking.totalPrice(), defaultCurrency, effectiveKey));

        String outcome = request.simulatedOutcome() == null ? null : request.simulatedOutcome().trim();
        if (!"PENDING".equalsIgnoreCase(outcome)) {
            PaymentProvider.ProviderResult result = paymentProvider.execute(
                    attempt.getId(), booking.id(), attempt.getAmount(), attempt.getCurrency(), outcome);
            UUID effectiveCorrelationId = correlationId != null ? correlationId : UUID.randomUUID();
            if (result.succeeded()) {
                attempt.markSucceeded(result.providerReference());
                enqueueOutboxEvent(
                        EVENT_PAYMENT_SUCCEEDED,
                        attempt.getId(),
                        effectiveCorrelationId,
                        new PaymentSucceededEvent(attempt.getId(), attempt.getBookingId()));
            } else if (result.failureReason() != null) {
                attempt.markFailed(result.providerReference(), result.failureReason());
                enqueueOutboxEvent(
                        EVENT_PAYMENT_FAILED,
                        attempt.getId(),
                        effectiveCorrelationId,
                        new PaymentFailedEvent(attempt.getId(), attempt.getBookingId()));
            }
            attempt = paymentRepo.save(attempt);
        }

        return PaymentAttemptResponse.from(attempt);
    }

    @Transactional(readOnly = true)
    public PaymentAttemptResponse getAttempt(UUID paymentId, Long ownerId) {
        return paymentRepo.findByIdAndCustomerId(paymentId, ownerId)
                .map(PaymentAttemptResponse::from)
                .orElseThrow(() -> new ResourceNotFoundException("PaymentAttempt", paymentId));
    }

    @Transactional(readOnly = true)
    public List<PaymentAttemptResponse> listMyAttempts(Long ownerId) {
        return paymentRepo.findByCustomerIdOrderByCreatedAtDesc(ownerId)
                .stream()
                .map(PaymentAttemptResponse::from)
                .toList();
    }

    @Transactional
    public void handleWebhook(String rawBody, String signature, Long timestamp, UUID correlationId) {
        webhookSignatureVerifier.verify(rawBody, signature, timestamp);

        WebhookProviderPayload payload = parseWebhookPayload(rawBody);
        PaymentStatus targetStatus = parseTerminalStatus(payload.status());
        String payloadHash = sha256Hex(rawBody);

        Optional<WebhookDelivery> existingDelivery = webhookDeliveryRepo.findById(payload.providerEventId());
        if (existingDelivery.isPresent()) {
            if (existingDelivery.get().getPayloadHash().equals(payloadHash)) {
                return;
            }
            throw new BusinessRuleException(
                    "Conflicting webhook payload for providerEventId " + payload.providerEventId());
        }

        PaymentAttempt attempt = paymentRepo.findById(payload.paymentId())
                .orElseThrow(() -> new ResourceNotFoundException("PaymentAttempt", payload.paymentId()));

        if (attempt.getStatus() == targetStatus) {
            webhookDeliveryRepo.save(
                    new WebhookDelivery(payload.providerEventId(), attempt.getId(), targetStatus, payloadHash));
            return;
        }
        if (attempt.getStatus() != PaymentStatus.PENDING) {
            throw new BusinessRuleException(
                    "PaymentAttempt " + attempt.getId() + " is already in terminal state " + attempt.getStatus());
        }

        UUID effectiveCorrelationId = correlationId != null ? correlationId : UUID.randomUUID();
        String providerRef = "webhook-" + payload.providerEventId();
        if (targetStatus == PaymentStatus.SUCCEEDED) {
            attempt.markSucceeded(providerRef);
            enqueueOutboxEvent(
                    EVENT_PAYMENT_SUCCEEDED,
                    attempt.getId(),
                    effectiveCorrelationId,
                    new PaymentSucceededEvent(attempt.getId(), attempt.getBookingId()));
        } else {
            attempt.markFailed(providerRef, "PROVIDER_WEBHOOK_FAILED");
            enqueueOutboxEvent(
                    EVENT_PAYMENT_FAILED,
                    attempt.getId(),
                    effectiveCorrelationId,
                    new PaymentFailedEvent(attempt.getId(), attempt.getBookingId()));
        }

        paymentRepo.save(attempt);
        webhookDeliveryRepo.save(
                new WebhookDelivery(payload.providerEventId(), attempt.getId(), targetStatus, payloadHash));
    }

    @Transactional
    public RefundResponse compensateRefund(UUID paymentId, String reason, String idempotencyKey, UUID correlationId) {
        return compensateRefund(paymentId, null, reason, idempotencyKey, correlationId);
    }

    @Transactional
    public RefundResponse compensateRefund(
            UUID paymentId, BigDecimal requestedAmount, String reason, String idempotencyKey, UUID correlationId) {
        String effectiveKey = (idempotencyKey == null || idempotencyKey.isBlank())
                ? "saga-refund-" + paymentId
                : idempotencyKey.trim();

        Optional<Refund> existing = refundRepo.findByPaymentAttemptIdAndIdempotencyKey(paymentId, effectiveKey);
        if (existing.isPresent()) {
            return RefundResponse.from(existing.get());
        }

        PaymentAttempt attempt = paymentRepo.findById(paymentId)
                .orElseThrow(() -> new ResourceNotFoundException("PaymentAttempt", paymentId));
        if (attempt.getStatus() != PaymentStatus.SUCCEEDED) {
            throw new BusinessRuleException("Only a SUCCEEDED payment can be refunded");
        }

        BigDecimal alreadyRefunded = refundRepo.findByPaymentAttemptIdOrderByCreatedAtDesc(paymentId).stream()
                .filter(r -> r.getStatus() == RefundStatus.SUCCEEDED)
                .map(Refund::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal remaining = attempt.getAmount().subtract(alreadyRefunded);
        BigDecimal refundAmount = (requestedAmount != null && requestedAmount.signum() > 0)
                ? requestedAmount
                : remaining;
        if (refundAmount.signum() <= 0 || refundAmount.compareTo(remaining) > 0) {
            throw new BusinessRuleException("Refund amount exceeds remaining refundable payment amount");
        }

        String effectiveReason = (reason == null || reason.isBlank()) ? "SAGA_COMPENSATION" : reason.trim();
        Refund refund = new Refund(
                attempt.getId(),
                refundAmount,
                attempt.getCurrency(),
                effectiveReason,
                effectiveKey);
        refund.markSucceeded();
        Refund saved = refundRepo.saveAndFlush(refund);

        UUID effectiveCorrelationId = correlationId != null ? correlationId : UUID.randomUUID();
        enqueueOutboxEvent(
                EVENT_PAYMENT_REFUNDED,
                attempt.getId(),
                effectiveCorrelationId,
                new PaymentRefundedEvent(
                        saved.getId(),
                        attempt.getId(),
                        attempt.getBookingId(),
                        saved.getAmount(),
                        saved.getCurrency(),
                        saved.getReason(),
                        attempt.getCustomerId()));

        return RefundResponse.from(saved);
    }

    @Transactional
    public boolean handleBookingCompensationEvent(
            UUID eventId,
            String eventType,
            UUID bookingId,
            UUID correlationId) {
        return handleBookingCompensationEvent(eventId, eventType, bookingId, null, correlationId);
    }

    @Transactional
    public boolean handleBookingCompensationEvent(
            UUID eventId,
            String eventType,
            UUID bookingId,
            BigDecimal refundAmount,
            UUID correlationId) {
        if (!sagaClaim.claim(eventId, eventType)) return false;

        if ("BookingCancelled".equals(eventType)
                || "BookingExpired".equals(eventType)
                || "BookingTicketsCancelled".equals(eventType)) {
            List<PaymentAttempt> attempts = paymentRepo.findByBookingIdOrderByCreatedAtDesc(bookingId);
            for (PaymentAttempt attempt : attempts) {
                if (attempt.getStatus() == PaymentStatus.SUCCEEDED) {
                    compensateRefund(
                            attempt.getId(),
                            refundAmount,
                            "SAGA_" + eventType,
                            "saga-" + eventId,
                            correlationId);
                    break;
                }
            }
        }
        return true;
    }

    private PayableBookingView fetchPayableBooking(UUID bookingId, String bearerToken) {
        try {
            return bookingClient.getPayable(bookingId, bearerToken);
        } catch (FeignException.NotFound ex) {
            throw new ResourceNotFoundException("Booking", bookingId);
        }
    }

    private void enqueueOutboxEvent(String eventType, UUID aggregateId, UUID correlationId, Object payload) {
        String payloadJson = json.writeValueAsString(payload);
        outboxRepo.save(new PaymentOutboxEvent(
                UUID.randomUUID(),
                eventType,
                EVENT_VERSION,
                Instant.now(),
                aggregateId,
                correlationId,
                payloadJson));
    }

    private WebhookProviderPayload parseWebhookPayload(String rawBody) {
        WebhookProviderPayload payload;
        try {
            payload = json.readValue(rawBody, WebhookProviderPayload.class);
        } catch (JacksonException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid webhook JSON payload", ex);
        }
        if (payload == null
                || payload.providerEventId() == null || payload.providerEventId().isBlank()
                || payload.paymentId() == null
                || payload.status() == null || payload.status().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing required webhook payload fields");
        }
        return payload;
    }

    private PaymentStatus parseTerminalStatus(String rawStatus) {
        String normalized = rawStatus.trim().toUpperCase(Locale.ROOT);
        if ("SUCCEEDED".equals(normalized)) {
            return PaymentStatus.SUCCEEDED;
        }
        if ("FAILED".equals(normalized)) {
            return PaymentStatus.FAILED;
        }
        throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST, "Webhook status must be SUCCEEDED or FAILED");
    }

    private String resolveIdempotencyKey(String bodyKey, String headerKey) {
        if (bodyKey != null && !bodyKey.isBlank()) {
            return bodyKey.trim();
        }
        if (headerKey != null && !headerKey.isBlank()) {
            return headerKey.trim();
        }
        return null;
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return LOWER_HEX.formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }
}
