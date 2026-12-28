package com.ticketflow.notificationservice.service;

import com.ticketflow.kafka.exceptions.RetryableEventException;
import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.notificationservice.channels.NotificationChannelAdapter;
import com.ticketflow.notificationservice.client.CustomerRecipientFeignClient;
import com.ticketflow.notificationservice.client.RecipientView;
import com.ticketflow.notificationservice.client.ServiceTokenProvider;
import com.ticketflow.notificationservice.entities.AttemptResult;
import com.ticketflow.notificationservice.entities.DeliveryAttempt;
import com.ticketflow.notificationservice.entities.NotificationChannel;
import com.ticketflow.notificationservice.entities.NotificationPurpose;
import com.ticketflow.notificationservice.entities.NotificationRequest;
import com.ticketflow.notificationservice.entities.NotificationStatus;
import com.ticketflow.notificationservice.exceptions.MissingRecipientException;
import com.ticketflow.notificationservice.repos.DeliveryAttemptRepo;
import com.ticketflow.notificationservice.repos.NotificationRepo;
import feign.FeignException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);
    private static final List<NotificationChannel> DEFAULT_CHANNELS =
            List.of(NotificationChannel.EMAIL, NotificationChannel.IN_APP);

    private final NotificationRepo notificationRepo;
    private final DeliveryAttemptRepo attemptRepo;
    private final CustomerRecipientFeignClient customerClient;
    private final ServiceTokenProvider tokenProvider;
    private final Map<NotificationChannel, NotificationChannelAdapter> adapters;
    private final Counter sentCounter;
    private final Counter failureCounter;

    public NotificationService(
            NotificationRepo notificationRepo,
            DeliveryAttemptRepo attemptRepo,
            CustomerRecipientFeignClient customerClient,
            ServiceTokenProvider tokenProvider,
            List<NotificationChannelAdapter> adapterList,
            MeterRegistry meterRegistry) {
        this.notificationRepo = notificationRepo;
        this.attemptRepo = attemptRepo;
        this.customerClient = customerClient;
        this.tokenProvider = tokenProvider;
        this.adapters = new EnumMap<>(NotificationChannel.class);
        for (NotificationChannelAdapter adapter : adapterList) {
            this.adapters.put(adapter.channel(), adapter);
        }
        this.sentCounter = meterRegistry.counter("notification.delivery.sent");
        this.failureCounter = meterRegistry.counter("notification.delivery.failures");
    }

    public void handleDomainEvent(DomainEvent<JsonNode> event) {
        handleDomainEvent(event, DEFAULT_CHANNELS);
    }

    public void handleDomainEvent(DomainEvent<JsonNode> event, List<NotificationChannel> channels) {
        Long customerId = extractCustomerId(event.payload());
        if (customerId == null) {
            log.debug("Skipping notification for eventId={} eventType={}: no customerId in payload",
                    event.eventId(), event.eventType());
            return;
        }

        NotificationPurpose purpose = resolvePurpose(event.eventType());
        String subject = buildSubject(event.eventType());
        String body = buildBody(event);

        RuntimeException retryableFailure = null;
        for (NotificationChannel channel : channels) {
            try {
                dispatchChannel(event, customerId, channel, purpose, subject, body);
            } catch (RetryableEventException ex) {
                retryableFailure = ex;
            }
        }
        if (retryableFailure != null) {
            throw retryableFailure;
        }
    }

    private void dispatchChannel(
            DomainEvent<JsonNode> event,
            Long customerId,
            NotificationChannel channel,
            NotificationPurpose purpose,
            String subject,
            String body) {
        NotificationRequest request = findOrCreateRequest(event, customerId, channel, purpose, subject, body);
        if (request == null || isTerminal(request.getStatus())) {
            return;
        }

        NotificationChannelAdapter adapter = adapters.get(channel);
        if (adapter == null) {
            log.warn("No adapter registered for channel={} eventId={}", channel, event.eventId());
            return;
        }

        Instant now = Instant.now();
        int attemptNo = attemptRepo.countByNotificationRequestId(request.getId()) + 1;

        RecipientView recipient;
        try {
            recipient = customerClient.notificationRecipient(
                    tokenProvider.bearerToken(), customerId, purpose, channel);
        } catch (FeignException ex) {
            if (ex.status() == 403 || ex.status() == 404) {
                recordAttempt(request.getId(), attemptNo, AttemptResult.SKIPPED_OPT_OUT, "HTTP_" + ex.status(), now);
                request.markSkippedOptOut(now);
                notificationRepo.save(request);
                log.info("Notification skipped due to opt-out/not-found status={} eventId={} channel={}",
                        ex.status(), event.eventId(), channel);
                return;
            }
            recordFailure(request, attemptNo, "FEIGN_" + ex.status(), now);
            throw new RetryableEventException("Transient error fetching recipient from customer-service", ex);
        }

        try {
            adapter.send(request, recipient);
            recordAttempt(request.getId(), attemptNo, AttemptResult.SENT, null, now);
            request.markSent(now);
            notificationRepo.save(request);
            sentCounter.increment();
        } catch (MissingRecipientException ex) {
            recordFailure(request, attemptNo, "MISSING_RECIPIENT", now);
            log.warn("Missing recipient for eventId={} channel={} correlationId={}",
                    event.eventId(), channel, event.correlationId());
        } catch (RuntimeException ex) {
            recordFailure(request, attemptNo, ex.getClass().getSimpleName(), now);
            throw new RetryableEventException("Transient channel delivery failure", ex);
        }
    }

    private NotificationRequest findOrCreateRequest(
            DomainEvent<JsonNode> event,
            Long customerId,
            NotificationChannel channel,
            NotificationPurpose purpose,
            String subject,
            String body) {
        var existing = notificationRepo.findByEventIdAndChannel(event.eventId(), channel);
        if (existing.isPresent()) {
            return existing.get();
        }
        try {
            NotificationRequest created = new NotificationRequest(
                    event.eventId(),
                    event.eventType(),
                    customerId,
                    channel,
                    purpose,
                    event.correlationId(),
                    subject,
                    body,
                    Instant.now());
            return notificationRepo.saveAndFlush(created);
        } catch (DataIntegrityViolationException ex) {
            return notificationRepo.findByEventIdAndChannel(event.eventId(), channel).orElse(null);
        }
    }

    @Transactional
    public void markDeadLettered(UUID eventId) {
        Instant now = Instant.now();
        List<NotificationRequest> requests = notificationRepo.findByEventId(eventId);
        for (NotificationRequest request : requests) {
            if (request.getStatus() == NotificationStatus.FAILED || request.getStatus() == NotificationStatus.PENDING) {
                request.markDlq(now);
                notificationRepo.save(request);
            }
        }
    }

    @Transactional(readOnly = true)
    public List<NotificationRequest> listForCustomer(Long customerId) {
        return notificationRepo.findByCustomerIdOrderByCreatedAtDesc(customerId);
    }

    private void recordFailure(NotificationRequest request, int attemptNo, String errorCode, Instant now) {
        recordAttempt(request.getId(), attemptNo, AttemptResult.FAILED, errorCode, now);
        request.markFailed(now);
        notificationRepo.save(request);
        failureCounter.increment();
    }

    private void recordAttempt(
            UUID requestId, int attemptNo, AttemptResult result, String errorCode, Instant attemptedAt) {
        attemptRepo.save(new DeliveryAttempt(requestId, attemptNo, result, errorCode, attemptedAt));
    }

    private static boolean isTerminal(NotificationStatus status) {
        return status == NotificationStatus.SENT
                || status == NotificationStatus.SKIPPED_OPT_OUT
                || status == NotificationStatus.DLQ;
    }

    private static Long extractCustomerId(JsonNode payload) {
        if (payload == null) {
            return null;
        }
        JsonNode node = payload.path("customerId");
        return node.isIntegralNumber() ? node.asLong() : null;
    }

    private static NotificationPurpose resolvePurpose(String eventType) {
        return switch (eventType) {
            case "EventPublished", "EventClosed" -> NotificationPurpose.INFORMATIONAL;
            default -> NotificationPurpose.TRANSACTIONAL;
        };
    }

    private static String buildSubject(String eventType) {
        return switch (eventType) {
            case "BookingConfirmed" -> "Booking confirmed";
            case "BookingCancelled" -> "Booking cancelled";
            case "BookingExpired" -> "Booking expired";
            case "PaymentSucceeded" -> "Payment received";
            case "PaymentFailed" -> "Payment failed";
            case "PaymentRefunded" -> "Payment refunded";
            case "TicketIssued" -> "Your ticket is ready";
            case "EventPublished" -> "New event published";
            case "EventClosed" -> "Event closed";
            default -> "TicketFlow notification";
        };
    }

    private static String buildBody(DomainEvent<JsonNode> event) {
        return "Event " + event.eventType() + " (ref " + event.aggregateId() + ")";
    }
}
