package com.ticketflow.notificationservice.service;

import com.ticketflow.kafka.exceptions.RetryableEventException;
import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.notificationservice.channels.NotificationChannelAdapter;
import com.ticketflow.notificationservice.client.CustomerRecipientFeignClient;
import com.ticketflow.notificationservice.client.EventCatalogueFeignClient;
import com.ticketflow.notificationservice.client.EventDetailsView;
import com.ticketflow.notificationservice.client.RecipientView;
import com.ticketflow.notificationservice.client.ServiceTokenProvider;
import com.ticketflow.notificationservice.entities.AttemptResult;
import com.ticketflow.notificationservice.entities.DeliveryAttempt;
import com.ticketflow.notificationservice.entities.NotificationChannel;
import com.ticketflow.notificationservice.entities.NotificationPurpose;
import com.ticketflow.notificationservice.entities.NotificationRequest;
import com.ticketflow.notificationservice.entities.NotificationStatus;
import com.ticketflow.notificationservice.exceptions.MissingRecipientException;
import com.ticketflow.notificationservice.pdf.PdfDetails;
import com.ticketflow.notificationservice.repos.DeliveryAttemptRepo;
import com.ticketflow.notificationservice.repos.NotificationRepo;
import feign.FeignException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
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
    private final EventCatalogueFeignClient eventClient;
    private final ServiceTokenProvider tokenProvider;
    private final Map<NotificationChannel, NotificationChannelAdapter> adapters;
    private final Map<UUID, PdfDetails> bookingDetailsCache = new ConcurrentHashMap<>();
    private final Counter sentCounter;
    private final Counter failureCounter;

    public NotificationService(
            NotificationRepo notificationRepo,
            DeliveryAttemptRepo attemptRepo,
            CustomerRecipientFeignClient customerClient,
            ServiceTokenProvider tokenProvider,
            List<NotificationChannelAdapter> adapterList,
            MeterRegistry meterRegistry) {
        this(notificationRepo, attemptRepo, customerClient, null, tokenProvider, adapterList, meterRegistry);
    }

    @Autowired
    public NotificationService(
            NotificationRepo notificationRepo,
            DeliveryAttemptRepo attemptRepo,
            CustomerRecipientFeignClient customerClient,
            ObjectProvider<EventCatalogueFeignClient> eventClientProvider,
            ServiceTokenProvider tokenProvider,
            List<NotificationChannelAdapter> adapterList,
            MeterRegistry meterRegistry) {
        this.notificationRepo = notificationRepo;
        this.attemptRepo = attemptRepo;
        this.customerClient = customerClient;
        this.eventClient = eventClientProvider != null ? eventClientProvider.getIfAvailable() : null;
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
        String subject = buildSubject(event);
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
        } catch (RuntimeException ex) {
            FeignException feignEx = unwrapFeignException(ex);
            if (feignEx != null && (feignEx.status() == 403 || feignEx.status() == 404)) {
                recordAttempt(request.getId(), attemptNo, AttemptResult.SKIPPED_OPT_OUT, "HTTP_" + feignEx.status(), now);
                request.markSkippedOptOut(now);
                notificationRepo.save(request);
                log.info("Notification skipped due to opt-out/not-found status={} eventId={} channel={}",
                        feignEx.status(), event.eventId(), channel);
                return;
            }
            String code = feignEx != null ? "FEIGN_" + feignEx.status() : ex.getClass().getSimpleName();
            recordFailure(request, attemptNo, code, now);
            throw new RetryableEventException("Transient error fetching recipient from customer-service", ex);
        }

        try {
            PdfDetails pdfDetails = resolvePdfDetails(event);
            adapter.send(request, recipient, pdfDetails);
            recordAttempt(request.getId(), attemptNo, AttemptResult.SENT, null, now);
            request.markSent(now);
            notificationRepo.save(request);
            sentCounter.increment();
        } catch (MissingRecipientException ex) {
            recordFailure(request, attemptNo, "MISSING_RECIPIENT", now);
            log.warn("Missing recipient for eventId={} channel={} correlationId={}",
                    event.eventId(), channel, event.correlationId());
        } catch (RuntimeException ex) {
            log.error("Channel delivery failed channel={} eventId={} error={}",
                    channel, event.eventId(), ex.getMessage(), ex);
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

    private static String buildSubject(DomainEvent<JsonNode> event) {
        String eventType = event.eventType();
        if ("BookingCancelled".equals(eventType)) {
            BigDecimal refundAmount = readDecimal(event.payload(), "refundAmount");
            boolean postPayment = event.payload() != null && event.payload().path("postPayment").asBoolean(false);
            if (postPayment || (refundAmount != null && refundAmount.signum() > 0)) {
                return "Annulation confirmée — Remboursement validé";
            }
            return "Booking cancelled";
        }
        return switch (eventType) {
            case "BookingConfirmed" -> "Booking confirmed";
            case "BookingTicketsCancelled" -> "Annulation de billet(s) — Remboursement validé";
            case "BookingExpired" -> "Booking expired";
            case "PaymentSucceeded" -> "Payment received";
            case "PaymentFailed" -> "Payment failed";
            case "PaymentRefunded" -> "Remboursement effectué";
            case "TicketIssued" -> "Your ticket is ready";
            case "EventPublished" -> "New event published";
            case "EventClosed" -> "Event closed";
            default -> "TicketFlow notification";
        };
    }

    private static String buildBody(DomainEvent<JsonNode> event) {
        JsonNode payload = event.payload();
        String eventType = event.eventType();
        String eventTitle = readText(payload, "eventTitle");
        String label = eventTitle != null ? "« " + eventTitle + " »" : "votre événement";
        Integer qty = readInt(payload, "quantity");
        String qtyText = qty != null && qty > 0 ? qty + " billet(s)" : "vos billets";

        if ("BookingCancelled".equals(eventType)) {
            BigDecimal refundAmount = readDecimal(payload, "refundAmount");
            boolean postPayment = payload != null && payload.path("postPayment").asBoolean(false);
            String currency = readText(payload, "currency");
            String curr = (currency != null && !"EUR".equalsIgnoreCase(currency)) ? currency : "MAD";
            if (postPayment || (refundAmount != null && refundAmount.signum() > 0)) {
                String amountText = refundAmount != null ? refundAmount.stripTrailingZeros().toPlainString() + " " + curr : "le montant payé";
                return "Votre réservation pour " + label + " (" + qtyText + ") a bien été annulée. "
                        + "Un remboursement automatique de " + amountText + " a été enregistré (aucun débit réel sur cette plateforme de démonstration).";
            }
            return "Votre réservation pour " + label + " a été annulée avant paiement.";
        }
        if ("BookingTicketsCancelled".equals(eventType)) {
            BigDecimal refundAmount = readDecimal(payload, "refundAmount");
            Integer remaining = readInt(payload, "remainingQuantity");
            String currency = readText(payload, "currency");
            String curr = (currency != null && !"EUR".equalsIgnoreCase(currency)) ? currency : "MAD";
            String amountText = refundAmount != null ? refundAmount.stripTrailingZeros().toPlainString() + " " + curr : "le montant correspondant";
            String remainingText = remaining != null ? " (" + remaining + " billet(s) reste(nt) valide(s))" : "";
            return "L'annulation de " + qtyText + " pour " + label + " est confirmée" + remainingText + ". "
                    + "Un remboursement automatique de " + amountText + " a été enregistré (aucun débit réel sur cette plateforme de démonstration).";
        }
        if ("PaymentRefunded".equals(eventType)) {
            BigDecimal amount = readDecimal(payload, "amount");
            String currency = readText(payload, "currency");
            String curr = (currency != null && !"EUR".equalsIgnoreCase(currency)) ? currency : "MAD";
            String amountText = amount != null ? amount.stripTrailingZeros().toPlainString() + " " + curr : "";
            return "Votre remboursement de " + amountText + " a bien été validé pour votre commande TicketFlow.";
        }
        return "Event " + event.eventType() + " (ref " + event.aggregateId() + ")";
    }

    private PdfDetails resolvePdfDetails(DomainEvent<JsonNode> event) {
        JsonNode payload = event.payload();
        UUID bookingId = readUuid(payload, "bookingId");
        if (bookingId == null && event.eventType() != null && event.eventType().startsWith("Booking")) {
            bookingId = event.aggregateId();
        }
        UUID ticketId = readUuid(payload, "ticketId");
        if (ticketId == null && "TicketIssued".equals(event.eventType())) {
            ticketId = event.aggregateId();
        }
        UUID eventId = readUuid(payload, "eventId");
        String eventTitle = readText(payload, "eventTitle");
        String venue = readText(payload, "venue");
        String city = readText(payload, "city");
        Instant startsAt = readInstant(payload, "startsAt");
        Integer seatNo = readInt(payload, "seatNo");
        Integer quantity = readInt(payload, "quantity");
        String tierLabel = readText(payload, "tierLabel");
        BigDecimal totalPrice = readDecimal(payload, "totalPrice");
        if (totalPrice == null) {
            totalPrice = readDecimal(payload, "amount");
        }
        String currency = readText(payload, "currency");

        PdfDetails details = new PdfDetails(
                bookingId,
                ticketId,
                eventId,
                eventTitle,
                venue,
                city,
                startsAt,
                seatNo,
                quantity,
                tierLabel,
                totalPrice,
                currency);

        if (bookingId != null) {
            PdfDetails cached = bookingDetailsCache.get(bookingId);
            if (cached != null) {
                details = details.mergeWith(cached);
            }
        }

        UUID lookupEventId = details.eventId();
        boolean missingEventInfo = details.eventTitle() == null
                || details.venue() == null
                || details.city() == null
                || details.startsAt() == null;
        if (lookupEventId != null && eventClient != null && missingEventInfo) {
            try {
                EventDetailsView eventView = eventClient.getEvent(lookupEventId);
                if (eventView != null) {
                    details = details.mergeWith(new PdfDetails(
                            null,
                            null,
                            eventView.id(),
                            eventView.title(),
                            eventView.venue(),
                            eventView.city(),
                            eventView.startsAt(),
                            null,
                            null,
                            null,
                            null,
                            null));
                }
            } catch (Exception ex) {
                log.warn("Unable to enrich PDF with event details for eventId={}: {}", lookupEventId, ex.getMessage());
            }
        }

        if (bookingId != null) {
            bookingDetailsCache.put(bookingId, details);
        }
        return details;
    }

    private static String readText(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            return null;
        }
        String val = node.get(field).asText(null);
        return (val == null || val.isBlank()) ? null : val;
    }

    private static UUID readUuid(JsonNode node, String field) {
        return parseUuid(readText(node, field));
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static Integer readInt(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            return null;
        }
        JsonNode child = node.get(field);
        return child.canConvertToInt() ? child.asInt() : null;
    }

    private static BigDecimal readDecimal(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            return null;
        }
        JsonNode child = node.get(field);
        if (child.isNumber()) {
            return child.decimalValue();
        }
        try {
            return new BigDecimal(child.asText());
        } catch (Exception ex) {
            return null;
        }
    }

    private static Instant readInstant(JsonNode node, String field) {
        String raw = readText(node, field);
        if (raw == null) {
            return null;
        }
        try {
            return Instant.parse(raw);
        } catch (Exception ex) {
            return null;
        }
    }

    private static FeignException unwrapFeignException(Throwable ex) {
        for (Throwable cur = ex; cur != null; cur = cur.getCause()) {
            if (cur instanceof FeignException feign) {
                return feign;
            }
        }
        return null;
    }
}
