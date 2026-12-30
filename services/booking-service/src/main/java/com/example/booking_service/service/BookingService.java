package com.example.booking_service.service;

import com.example.booking_service.client.EventCatalogueFeignClient;
import com.example.booking_service.client.EventInventoryFeignClient;
import com.example.booking_service.client.ServiceTokenProvider;
import com.example.booking_service.client.TicketInternalFeignClient;
import com.example.booking_service.client.dto.InventoryCommitRequest;
import com.example.booking_service.client.dto.InventoryHoldRequest;
import com.example.booking_service.client.dto.InventoryHoldView;
import com.example.booking_service.client.dto.EventView;
import com.example.booking_service.dto.*;
import com.example.booking_service.entities.*;
import com.example.booking_service.events.BookingEventPublisher;
import com.example.booking_service.exceptions.*;
import com.example.booking_service.repos.*;
import feign.FeignException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.server.ResponseStatusException;

/**
 * Remote calls (catalogue, token, holds) stay outside the short transactions opened through {@code tx}.
 * The class is deliberately not transactional: even NOT_SUPPORTED would keep a connection for the whole call.
 */
@Service
public class BookingService {
    private static final Logger log = LoggerFactory.getLogger(BookingService.class);
    public static final Duration HOLD_TTL = Duration.ofMinutes(15);
    /** States shown to customers, from the most to the least urgent when lines differ. */
    private static final List<HoldState> PUBLIC_STATES = List.of(HoldState.COMMITTING, HoldState.RELEASE_PENDING,
            HoldState.HELD, HoldState.COMMITTED, HoldState.EXPIRED, HoldState.RELEASED);
    private static final int MAX_KEY_LENGTH = 255;
    private static final int MAX_CONFLICT_RETRIES = 3;
    /** At most half a second for a simultaneous request with the same key to finish saving. */
    private static final int SAME_KEY_READS = 5;
    private static final Duration SAME_KEY_PAUSE = Duration.ofMillis(100);

    private final BookingRepo bookings;
    private final SeatInventoryRepo seats;
    private final EventCatalogueFeignClient events;
    private final EventInventoryFeignClient inventory;
    private final ServiceTokenProvider serviceTokens;
    private final InventoryCompensationService compensation;
    private final TransactionOperations tx;
    private final BookingEventPublisher eventPublisher;
    private final ProcessedPaymentEventRepo processedPaymentEvents;
    @Autowired(required = false)
    private TicketInternalFeignClient ticketClient;
    @Value("${ticketflow.booking.distributed-inventory:true}")
    private boolean distributedInventoryEnabled;

    public BookingService(BookingRepo bookings, SeatInventoryRepo seats,
            EventCatalogueFeignClient events, EventInventoryFeignClient inventory,
            ServiceTokenProvider serviceTokens, InventoryCompensationService compensation,
            TransactionOperations tx) {
        this(bookings, seats, events, inventory, serviceTokens, compensation, tx, null, null);
    }

    @Autowired
    public BookingService(BookingRepo bookings, SeatInventoryRepo seats,
            EventCatalogueFeignClient events, EventInventoryFeignClient inventory,
            ServiceTokenProvider serviceTokens, InventoryCompensationService compensation,
            TransactionOperations tx, BookingEventPublisher eventPublisher,
            ProcessedPaymentEventRepo processedPaymentEvents) {
        this.bookings = bookings;
        this.seats = seats;
        this.events = events;
        this.inventory = inventory;
        this.serviceTokens = serviceTokens;
        this.compensation = compensation;
        this.tx = tx;
        this.eventPublisher = eventPublisher;
        this.processedPaymentEvents = processedPaymentEvents;
    }

    public BookingResponse create(BookingRequest request, Long ownerId) {
        return create(new CreateBookingRequest(
                request.customerId(), request.eventId(), null, request.quantity(), null, null), ownerId);
    }

    public BookingResponse create(CreateBookingRequest request, Long ownerId) {
        return create(request, ownerId, false);
    }

    public BookingResponse create(CreateBookingRequest request, Long ownerId, boolean distributedInventory) {
        if (request.customerId() != null && !ownerId.equals(request.customerId()))
            throw new ResourceNotFoundException("Customer", request.customerId());

        String idempotencyKey = normalizeKey(request.idempotencyKey());
        if (idempotencyKey != null) {
            if (idempotencyKey.length() > MAX_KEY_LENGTH)
                throw new BusinessRuleException("Idempotency key must not exceed " + MAX_KEY_LENGTH + " characters");
            Optional<BookingResponse> existing = readByKey(idempotencyKey, ownerId);
            if (existing.isPresent()) return existing.get();
        }

        List<RequestedLine> requestedLines = resolveRequestedLines(request);
        int totalQuantity = requestedLines.stream().mapToInt(RequestedLine::quantity).sum();
        if (totalQuantity < 1 || totalQuantity > 10)
            throw new BusinessRuleException("Quantity must be between 1 and 10");

        EventView event;
        try { event = events.getPublished(request.eventId()); }
        catch (RuntimeException ex) {
            // The circuit breaker wraps Feign errors, so the status has to be looked up in the causes.
            if (InventoryCompensationService.httpStatus(ex).orElse(0) == 404)
                throw new ResourceNotFoundException("Published event", request.eventId());
            throw ex;
        }
        if (event == null || !request.eventId().equals(event.id()))
            throw new ResourceNotFoundException("Published event", request.eventId());
        Instant now = Instant.now();
        if (!"PUBLISHED".equals(event.status()) || event.startsAt() == null
                || !event.startsAt().isAfter(now))
            throw new BusinessRuleException("Event is not open for booking");
        if (event.title() == null || event.capacity() < 1)
            throw new BusinessRuleException("Event has incomplete booking information");

        List<ResolvedLine> resolvedLines = resolvePricedLines(event, requestedLines, now);

        if (distributedInventory && distributedInventoryEnabled
                && requestedLines.stream().allMatch(line -> line.tierId() != null)) {
            return createWithEventInventory(ownerId, event, resolvedLines, idempotencyKey);
        }

        return tx.execute(status -> {
            SeatInventory localSeats = seats.findById(event.id())
                    .orElseGet(() -> new SeatInventory(event.id(), event.capacity()));
            localSeats.reserve(totalQuantity);
            seats.saveAndFlush(localSeats);

            ResolvedLine first = resolvedLines.get(0);
            Booking booking = new Booking(ownerId, event.id(), event.title(), totalQuantity,
                    first.unitPrice(), idempotencyKey, now.plus(HOLD_TTL));
            for (ResolvedLine line : resolvedLines) {
                booking.addLine(event.id(), line.tierId(), null, line.quantity(),
                        line.unitPrice(), event.title(), line.tierLabel());
            }
            return BookingResponse.from(bookings.saveAndFlush(booking));
        });
    }

    private BookingResponse createWithEventInventory(Long ownerId, EventView event,
            List<ResolvedLine> resolvedLines, String idempotencyKey) {
        String authorization = serviceTokens.authorizationHeader();
        // A new id per attempt: Event replays the original hold for a known key, even once it is released.
        UUID bookingId = UUID.randomUUID();
        List<HoldReference> intents = compensation.registerIntents(bookingId, event.id(), resolvedLines.stream()
                .map(line -> new InventoryCompensationService.HoldIntent(line.tierId(), line.quantity())).toList());
        List<InventoryHoldView> holds = new ArrayList<>();
        try {
            for (HoldReference intent : intents) {
                InventoryHoldView hold = inventory.hold(event.id(), authorization, intent.getHoldKey(),
                        new InventoryHoldRequest(bookingId, intent.getTierId(), intent.getQuantity()));
                requireUsable(hold, intent);
                holds.add(hold);
            }
            return tx.execute(status -> {
                Booking booking = bookings.saveAndFlush(
                        bookingFrom(bookingId, ownerId, event, resolvedLines, holds, idempotencyKey));
                compensation.attachToBooking(bookingId, holds);
                return BookingResponse.from(booking);
            });
        } catch (RuntimeException failure) {
            // Leaves the lines alone if the booking was saved and only the acknowledgement was lost.
            compensation.renewTokenIfRefused(authorization, failure);
            compensation.compensateCreation(bookingId, holds, failure);
            Optional<BookingResponse> saved = findSaved(bookingId, idempotencyKey, ownerId);
            if (saved.isEmpty() && idempotencyKey != null
                    && InventoryCompensationService.httpStatus(failure).orElse(0) == 409)
                saved = awaitSameKey(idempotencyKey, ownerId);
            if (saved.isPresent()) return saved.get();
            throw InventoryCompensationService.hideTokenRefusal(failure);
        }
    }

    private static void requireUsable(InventoryHoldView hold, HoldReference intent) {
        if (hold == null || hold.holdId() == null || hold.expiresAt() == null || hold.unitPrice() == null
                || hold.quantity() != intent.getQuantity())
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Event inventory is unavailable");
    }

    private static Booking bookingFrom(UUID bookingId, Long ownerId, EventView event,
            List<ResolvedLine> resolvedLines, List<InventoryHoldView> holds, String idempotencyKey) {
        int quantity = holds.stream().mapToInt(InventoryHoldView::quantity).sum();
        Instant expiresAt = holds.stream().map(InventoryHoldView::expiresAt).min(Instant::compareTo).orElseThrow();
        InventoryHoldView first = holds.getFirst();
        Booking booking = new Booking(bookingId, ownerId, event.id(), first.title(), quantity,
                first.unitPrice(), idempotencyKey, expiresAt);
        for (int i = 0; i < holds.size(); i++) {
            InventoryHoldView hold = holds.get(i);
            booking.addLine(hold.eventId(), hold.tierId(), hold.holdId(), hold.quantity(),
                    hold.unitPrice(), hold.title(), resolvedLines.get(i).tierLabel());
        }
        return booking;
    }

    /** The booking of this attempt, or of a concurrent request with the same key. */
    private Optional<BookingResponse> findSaved(UUID bookingId, String idempotencyKey, Long ownerId) {
        try {
            Optional<BookingResponse> own = tx.execute(status ->
                    bookings.findById(bookingId).map(BookingResponse::from));
            if (own.isPresent() || idempotencyKey == null) return own;
            return readByKey(idempotencyKey, ownerId);
        } catch (RuntimeException databaseDown) {
            return Optional.empty();
        }
    }

    /** The seats may have just gone to the same request sent twice. No connection is held between reads. */
    private Optional<BookingResponse> awaitSameKey(String idempotencyKey, Long ownerId) {
        try {
            for (int read = 0; read < SAME_KEY_READS; read++) {
                Thread.sleep(SAME_KEY_PAUSE);
                Optional<BookingResponse> saved = readByKey(idempotencyKey, ownerId);
                if (saved.isPresent()) return saved;
            }
        } catch (InterruptedException stopping) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException databaseDown) {
            // The caller reports the original failure.
        }
        return Optional.empty();
    }

    private Optional<BookingResponse> readByKey(String key, Long ownerId) {
        return tx.execute(status ->
                bookings.findByIdempotencyKeyAndCustomerId(key, ownerId).map(BookingResponse::from));
    }

    @Transactional(readOnly = true)
    public Optional<BookingResponse> findByIdempotencyKey(String idempotencyKey, Long ownerId) {
        String key = normalizeKey(idempotencyKey);
        if (key == null) return Optional.empty();
        return bookings.findByIdempotencyKeyAndCustomerId(key, ownerId).map(BookingResponse::from);
    }

    @Transactional(readOnly = true)
    public BookingResponse get(UUID id, Long ownerId) { return BookingResponse.from(find(id, ownerId)); }

    @Transactional(readOnly = true)
    public boolean hasActiveObligations(Long customerId) {
        return bookings.existsByCustomerIdAndStatus(customerId, BookingStatus.PENDING);
    }

    @Transactional(readOnly = true)
    public List<BookingResponse> getByCustomer(Long customerId, Long ownerId) {
        if (!ownerId.equals(customerId)) throw new ResourceNotFoundException("Customer", customerId);
        return bookings.findByCustomerIdOrderByCreatedAtDesc(customerId).stream()
                .map(BookingResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public BookingHoldResponse getHold(UUID id, Long ownerId) {
        Booking booking = find(id, ownerId);
        Instant now = Instant.now();
        BookingStatus status = booking.effectiveStatus(now);
        return new BookingHoldResponse(id, status, publicHoldState(booking, status), booking.getExpiresAt(),
                status == BookingStatus.PENDING && !booking.isConfirming(), now);
    }

    private HoldState publicHoldState(Booking booking, BookingStatus status) {
        if (!hasEventHolds(booking)) return null;
        HoldState state = compensation.savedStates(booking.getId()).stream()
                // An abandoned release is still unfinished for the customer.
                .map(line -> line == HoldState.FAILED ? HoldState.RELEASE_PENDING : line)
                .filter(PUBLIC_STATES::contains)
                .min(Comparator.comparingInt(PUBLIC_STATES::indexOf))
                // Bookings older than hold references.
                .orElse(switch (status) {
                    case PENDING -> HoldState.HELD;
                    case CONFIRMED -> HoldState.COMMITTED;
                    case CANCELLED -> HoldState.RELEASED;
                    case EXPIRED -> HoldState.EXPIRED;
                });
        return status == BookingStatus.EXPIRED && state == HoldState.HELD ? HoldState.EXPIRED : state;
    }

    public BookingResponse cancel(UUID id, Long ownerId) {
        return cancel(id, ownerId, null);
    }

    /** The saved holds decide which inventory is released; the flag is kept for existing callers. */
    public BookingResponse cancel(UUID id, Long ownerId, boolean distributedInventory) {
        return cancel(id, ownerId, null);
    }

    public BookingResponse cancel(UUID id, Long ownerId, List<UUID> ticketIds) {
        BookingStatus initialStatus = tx.execute(status -> find(id, ownerId).getStatus());
        if (initialStatus == BookingStatus.CONFIRMED) {
            return cancelConfirmedBooking(id, ownerId, ticketIds);
        }
        boolean[] releaseHolds = new boolean[1];
        BookingResponse response = retryingConflicts(() -> {
            releaseHolds[0] = false;
            Booking booking = find(id, ownerId);
            if (booking.getStatus() == BookingStatus.CANCELLED) return BookingResponse.from(booking);
            if (booking.isConfirming()) throw new BusinessRuleException("Booking is being confirmed");
            if (booking.effectiveStatus(Instant.now()) == BookingStatus.EXPIRED)
                throw new BusinessRuleException("Booking has expired");
            booking.cancel();
            releaseHolds[0] = giveSeatsBack(booking);
            Booking saved = bookings.saveAndFlush(booking);
            publishBookingCancelled(saved, null);
            return BookingResponse.from(saved);
        });
        if (releaseHolds[0]) compensation.releaseNow(id);
        return response;
    }

    private BookingResponse cancelConfirmedBooking(UUID id, Long ownerId, List<UUID> ticketIds) {
        if (ticketIds == null || ticketIds.isEmpty()) {
            throw new BusinessRuleException("Veuillez préciser les billets à annuler pour une réservation confirmée.");
        }
        if (ticketClient == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Ticket service is unavailable");
        }
        String authorization = serviceTokens.authorizationHeader();
        TicketInternalFeignClient.CancelTicketsResult ticketResult;
        try {
            ticketResult = ticketClient.cancelTickets(id, authorization,
                    new TicketInternalFeignClient.CancelTicketsRequest(ticketIds));
        } catch (FeignException.BadRequest | FeignException.NotFound ex) {
            throw new BusinessRuleException("Billets invalides ou introuvables pour cette réservation.");
        } catch (FeignException.Conflict ex) {
            throw new BusinessRuleException("Un billet déjà utilisé ou scanné ne peut pas être annulé.");
        } catch (FeignException.Unauthorized ex) {
            serviceTokens.invalidate(authorization);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Ticket service authorization failed", ex);
        }
        if (ticketResult == null || ticketResult.cancelledTickets() == null
                || ticketResult.cancelledTickets().isEmpty()) {
            return tx.execute(status -> BookingResponse.from(find(id, ownerId)));
        }

        boolean[] releaseHolds = new boolean[1];
        BookingResponse response = retryingConflicts(() -> {
            releaseHolds[0] = false;
            Booking booking = find(id, ownerId);
            if (booking.getStatus() == BookingStatus.CANCELLED) {
                return BookingResponse.from(booking);
            }
            BigDecimal refundAmount = computeRefundAmount(booking, ticketResult.cancelledTickets());
            int cancelledCount = ticketResult.cancelledTickets().size();
            if (ticketResult.remainingValidCount() <= 0) {
                booking.cancelConfirmed();
                releaseHolds[0] = giveSeatsBack(booking);
                Booking saved = bookings.saveAndFlush(booking);
                if (eventPublisher != null) {
                    eventPublisher.publishBookingCancelled(saved, refundAmount, true, null);
                }
                return BookingResponse.from(saved);
            } else {
                if (!hasEventHolds(booking) && booking.hasLocalSeats()) {
                    SeatInventory localSeats = seats.findById(booking.getEventId()).orElse(null);
                    if (localSeats != null) {
                        localSeats.release(cancelledCount);
                        seats.saveAndFlush(localSeats);
                    }
                }
                if (eventPublisher != null) {
                    eventPublisher.publishBookingTicketsCancelled(
                            booking, cancelledCount, ticketResult.remainingValidCount(), refundAmount, null);
                }
                return BookingResponse.from(booking);
            }
        });
        if (releaseHolds[0]) compensation.releaseNow(id);
        return response;
    }

    private static BigDecimal computeRefundAmount(
            Booking booking, List<TicketInternalFeignClient.CancelledTicket> cancelledTickets) {
        Map<UUID, BigDecimal> linePrices = new HashMap<>();
        if (booking.getLines() != null) {
            for (BookingLine line : booking.getLines()) {
                if (line.getId() != null && line.getUnitPrice() != null) {
                    linePrices.put(line.getId(), line.getUnitPrice());
                }
            }
        }
        BigDecimal total = BigDecimal.ZERO;
        for (TicketInternalFeignClient.CancelledTicket item : cancelledTickets) {
            BigDecimal unit = item.bookingLineId() != null
                    ? linePrices.getOrDefault(item.bookingLineId(), booking.getUnitPrice())
                    : booking.getUnitPrice();
            if (unit != null) {
                total = total.add(unit);
            }
        }
        return total;
    }

    /** Returns true when Event holds must be released after the transaction. */
    private boolean giveSeatsBack(Booking booking) {
        if (hasEventHolds(booking)) {
            compensation.requestRelease(booking);
            return true;
        }
        if (!booking.hasLocalSeats()) return false;
        SeatInventory localSeats = seats.findById(booking.getEventId())
                .orElseThrow(() -> new BusinessRuleException("Seat inventory not found"));
        localSeats.release(booking.getQuantity());
        seats.saveAndFlush(localSeats);
        return false;
    }

    public BookingSummaryResponse confirm(UUID id) {
        return confirm(id, null);
    }

    public BookingSummaryResponse confirm(UUID id, UUID paymentId) {
        List<HoldReference> toCommit = new ArrayList<>();
        boolean[] needsHoldCommit = new boolean[1];
        BookingSummaryResponse current = retryingConflicts(() -> {
            toCommit.clear();
            needsHoldCommit[0] = false;
            Booking booking = bookings.findById(id)
                    .orElseThrow(() -> new ResourceNotFoundException("Booking", id));
            if (!hasEventHolds(booking)) {
                if (booking.isExpiredAt(Instant.now())) throw new BusinessRuleException("Booking has expired");
                booking.confirm();
                Booking saved = bookings.saveAndFlush(booking);
                publishBookingConfirmed(saved, null);
                return BookingSummaryResponse.from(saved);
            }
            if (booking.getStatus() == BookingStatus.CONFIRMED && paymentId != null
                    && paymentId.equals(booking.getConfirmationPaymentId()))
                return BookingSummaryResponse.from(booking);
            if (booking.effectiveStatus(Instant.now()) == BookingStatus.EXPIRED)
                throw new BusinessRuleException("Booking has expired");
            if (paymentId == null)
                throw new BusinessRuleException("A paymentId is required to commit the Event inventory hold");
            // Recorded before Event is called, so an interrupted confirmation can be finished or undone.
            booking.beginConfirmation(paymentId);
            toCommit.addAll(compensation.requestCommit(booking));
            needsHoldCommit[0] = true;
            return BookingSummaryResponse.from(bookings.saveAndFlush(booking));
        });
        return needsHoldCommit[0] ? commitHolds(id, paymentId, toCommit, null, null, null) : current;
    }

    /**
     * Handles PaymentSucceeded from Kafka idempotently by eventId, committing Event holds before marking
     * CONFIRMED and writing BookingConfirmed to the outbox in the same transaction.
     */
    public BookingSummaryResponse confirmFromPayment(
            UUID eventId, String eventType, UUID bookingId, UUID paymentId, UUID correlationId) {
        if (isAlreadyProcessed(eventId)) {
            return bookings.findById(bookingId).map(BookingSummaryResponse::from).orElse(null);
        }
        List<HoldReference> toCommit = new ArrayList<>();
        boolean[] needsHoldCommit = new boolean[1];
        BookingSummaryResponse current = retryingConflicts(() -> {
            toCommit.clear();
            needsHoldCommit[0] = false;
            if (isAlreadyProcessed(eventId)) {
                return bookings.findById(bookingId).map(BookingSummaryResponse::from).orElse(null);
            }
            Booking booking = bookings.findById(bookingId)
                    .orElseThrow(() -> new ResourceNotFoundException("Booking", bookingId));
            if (booking.getStatus() == BookingStatus.CONFIRMED) {
                if (paymentId != null && !paymentId.equals(booking.getConfirmationPaymentId())) {
                    log.warn("Ignoring PaymentSucceeded for already confirmed bookingId={} existingPaymentId={} eventPaymentId={}",
                            bookingId, booking.getConfirmationPaymentId(), paymentId);
                }
                recordProcessedPaymentEvent(eventId, eventType);
                return BookingSummaryResponse.from(booking);
            }
            BookingStatus effective = booking.effectiveStatus(Instant.now());
            if (booking.getStatus() == BookingStatus.CANCELLED
                    || booking.getStatus() == BookingStatus.EXPIRED
                    || effective == BookingStatus.EXPIRED) {
                log.warn("Ignoring late {} eventId={} bookingId={} status={} effectiveStatus={}",
                        eventType, eventId, bookingId, booking.getStatus(), effective);
                recordProcessedPaymentEvent(eventId, eventType);
                return BookingSummaryResponse.from(booking);
            }
            if (!hasEventHolds(booking)) {
                booking.beginConfirmation(paymentId);
                booking.confirm();
                Booking saved = bookings.saveAndFlush(booking);
                publishBookingConfirmed(saved, correlationId);
                recordProcessedPaymentEvent(eventId, eventType);
                return BookingSummaryResponse.from(saved);
            }
            booking.beginConfirmation(paymentId);
            toCommit.addAll(compensation.requestCommit(booking));
            needsHoldCommit[0] = true;
            return BookingSummaryResponse.from(bookings.saveAndFlush(booking));
        });
        return needsHoldCommit[0]
                ? commitHolds(bookingId, paymentId, toCommit, correlationId, eventId, eventType)
                : current;
    }

    /**
     * Handles PaymentFailed from Kafka idempotently by eventId, cancelling PENDING bookings and releasing
     * seats/holds while publishing BookingCancelled to the outbox in the same transaction.
     */
    public BookingSummaryResponse cancelFromPaymentFailure(
            UUID eventId, String eventType, UUID bookingId, UUID paymentId, UUID correlationId) {
        if (isAlreadyProcessed(eventId)) {
            return bookings.findById(bookingId).map(BookingSummaryResponse::from).orElse(null);
        }
        boolean[] releaseHolds = new boolean[1];
        BookingSummaryResponse response = retryingConflicts(() -> {
            releaseHolds[0] = false;
            if (isAlreadyProcessed(eventId)) {
                return bookings.findById(bookingId).map(BookingSummaryResponse::from).orElse(null);
            }
            Booking booking = bookings.findById(bookingId)
                    .orElseThrow(() -> new ResourceNotFoundException("Booking", bookingId));
            if (booking.getStatus() == BookingStatus.CONFIRMED) {
                log.warn("Ignoring PaymentFailed for already confirmed bookingId={} eventId={}", bookingId, eventId);
                recordProcessedPaymentEvent(eventId, eventType);
                return BookingSummaryResponse.from(booking);
            }
            if (booking.getStatus() == BookingStatus.CANCELLED || booking.getStatus() == BookingStatus.EXPIRED) {
                recordProcessedPaymentEvent(eventId, eventType);
                return BookingSummaryResponse.from(booking);
            }
            if (booking.isConfirming() && paymentId != null && !paymentId.equals(booking.getConfirmationPaymentId())) {
                log.warn("Ignoring PaymentFailed for bookingId={} confirming with another paymentId", bookingId);
                recordProcessedPaymentEvent(eventId, eventType);
                return BookingSummaryResponse.from(booking);
            }
            booking.cancel();
            releaseHolds[0] = giveSeatsBack(booking);
            Booking saved = bookings.saveAndFlush(booking);
            publishBookingCancelled(saved, correlationId);
            recordProcessedPaymentEvent(eventId, eventType);
            return BookingSummaryResponse.from(saved);
        });
        if (releaseHolds[0]) compensation.releaseNow(bookingId);
        return response;
    }

    /** Called by the job for a confirmation that did not finish. */
    public void resumeConfirmation(UUID id, Instant now) {
        List<HoldReference> toCommit = compensation.claimConfirmation(id, now);
        if (toCommit.isEmpty()) return;
        UUID paymentId = bookings.findById(id).map(Booking::getConfirmationPaymentId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking", id));
        commitHolds(id, paymentId, toCommit, null, null, null);
    }

    private BookingSummaryResponse commitHolds(
            UUID id, UUID paymentId, List<HoldReference> lines, UUID correlationId, UUID eventId, String eventType) {
        for (HoldReference line : lines) {
            String authorization = null;
            try {
                authorization = serviceTokens.authorizationHeader();
                inventory.commit(line.getEventId(), line.getHoldId(), authorization,
                        "booking-commit-" + id + "-" + paymentId + "-" + line.getHoldId(),
                        new InventoryCommitRequest(id, paymentId));
            } catch (RuntimeException failure) {
                compensation.renewTokenIfRefused(authorization, failure);
                compensation.recordCommitFailure(line, failure);
                int status = InventoryCompensationService.httpStatus(failure).orElse(0);
                if ((status == 404 || status == 409) && abandonIfOverdue(id)) {
                    compensation.releaseNow(id);
                    throw new BusinessRuleException("Booking has expired");
                }
                throw InventoryCompensationService.hideTokenRefusal(failure);
            }
        }
        return retryingConflicts(() -> {
            Booking booking = bookings.findById(id)
                    .orElseThrow(() -> new ResourceNotFoundException("Booking", id));
            if (isAlreadyProcessed(eventId)) return BookingSummaryResponse.from(booking);
            if (booking.getStatus() != BookingStatus.CONFIRMED) {
                booking.confirm();
                compensation.markCommitted(booking);
                bookings.saveAndFlush(booking);
                publishBookingConfirmed(booking, correlationId);
            }
            recordProcessedPaymentEvent(eventId, eventType);
            return BookingSummaryResponse.from(booking);
        });
    }

    /** Event refused for good: past the deadline the seats cannot be confirmed any more. */
    private boolean abandonIfOverdue(UUID id) {
        return retryingConflicts(() -> {
            Booking booking = bookings.findById(id)
                    .orElseThrow(() -> new ResourceNotFoundException("Booking", id));
            if (!booking.isConfirming() || !booking.isExpiredAt(Instant.now())) return false;
            booking.expire();
            compensation.requestRelease(booking);
            Booking saved = bookings.saveAndFlush(booking);
            publishBookingExpired(saved, null);
            return true;
        });
    }

    public BookingSummaryResponse expire(UUID id) {
        boolean[] releaseHolds = new boolean[1];
        BookingSummaryResponse response = retryingConflicts(() -> {
            releaseHolds[0] = false;
            Booking booking = bookings.findById(id)
                    .orElseThrow(() -> new ResourceNotFoundException("Booking", id));
            if (booking.getStatus() == BookingStatus.EXPIRED) return BookingSummaryResponse.from(booking);
            if (booking.isConfirming()) throw new BusinessRuleException("Booking is being confirmed");
            booking.expire();
            // Older rows may have no local inventory to give back.
            if (hasEventHolds(booking) || seats.existsById(booking.getEventId()))
                releaseHolds[0] = giveSeatsBack(booking);
            Booking saved = bookings.saveAndFlush(booking);
            publishBookingExpired(saved, null);
            return BookingSummaryResponse.from(saved);
        });
        if (releaseHolds[0]) compensation.releaseNow(id);
        return response;
    }

    private boolean isAlreadyProcessed(UUID eventId) {
        return eventId != null && processedPaymentEvents != null && processedPaymentEvents.existsById(eventId);
    }

    private void recordProcessedPaymentEvent(UUID eventId, String eventType) {
        if (eventId != null && processedPaymentEvents != null && !processedPaymentEvents.existsById(eventId)) {
            processedPaymentEvents.save(new ProcessedPaymentEvent(eventId, eventType));
        }
    }

    private void publishBookingConfirmed(Booking booking, UUID correlationId) {
        if (eventPublisher != null) {
            eventPublisher.publishBookingConfirmed(booking, correlationId);
        }
    }

    private void publishBookingCancelled(Booking booking, UUID correlationId) {
        if (eventPublisher != null) {
            eventPublisher.publishBookingCancelled(booking, correlationId);
        }
    }

    private void publishBookingExpired(Booking booking, UUID correlationId) {
        if (eventPublisher != null) {
            eventPublisher.publishBookingExpired(booking, correlationId);
        }
    }

    private static boolean hasEventHolds(Booking booking) {
        return booking.getLines().stream().anyMatch(line -> line.getInventoryHoldId() != null);
    }

    /** Re-reads and decides again when another request changed the booking in the meantime. */
    private <T> T retryingConflicts(Supplier<T> work) {
        for (int attempt = 1; ; attempt++) {
            try {
                return tx.execute(status -> work.get());
            } catch (ConcurrencyFailureException | DataIntegrityViolationException conflict) {
                if (attempt == MAX_CONFLICT_RETRIES) throw conflict;
            }
        }
    }

    @Transactional(readOnly = true)
    public BookingSummaryResponse getPayable(UUID id) {
        Instant now = Instant.now();
        return bookings.findById(id)
                .filter(b -> b.getStatus() == BookingStatus.PENDING && !b.isExpiredAt(now) && !b.isConfirming())
                .map(BookingSummaryResponse::from)
                .orElseThrow(() -> new ResourceNotFoundException("Payable booking", id));
    }

    @Transactional(readOnly = true)
    public BookingSummaryResponse getConfirmed(UUID id) {
        return bookings.findById(id)
                .filter(b -> b.getStatus() == BookingStatus.CONFIRMED)
                .map(BookingSummaryResponse::confirmed)
                .orElseThrow(() -> new ResourceNotFoundException("Confirmed booking", id));
    }

    private Booking find(UUID id, Long ownerId) {
        return bookings.findByIdAndCustomerId(id, ownerId).orElseThrow(() -> new ResourceNotFoundException("Booking", id));
    }

    private static String normalizeKey(String key) {
        return (key == null || key.isBlank()) ? null : key.trim();
    }

    private List<RequestedLine> resolveRequestedLines(CreateBookingRequest request) {
        if (request.lines() != null && !request.lines().isEmpty()) {
            List<RequestedLine> result = new ArrayList<>();
            for (CreateBookingRequest.LineRequest line : request.lines()) {
                if (line.quantity() < 1 || line.quantity() > 10) {
                    throw new BusinessRuleException("Quantity must be between 1 and 10");
                }
                result.add(new RequestedLine(line.tierId(), line.quantity()));
            }
            return result;
        }
        if (request.quantity() == null || request.quantity() < 1 || request.quantity() > 10) {
            throw new BusinessRuleException("Quantity must be between 1 and 10");
        }
        return List.of(new RequestedLine(request.tierId(), request.quantity()));
    }

    private List<ResolvedLine> resolvePricedLines(EventView event, List<RequestedLine> requested, Instant now) {
        List<ResolvedLine> resolved = new ArrayList<>();
        for (RequestedLine req : requested) {
            if (req.tierId() != null) {
                EventView.TierView tier = event.tiers().stream()
                        .filter(t -> req.tierId().equals(t.id()))
                        .findFirst()
                        .orElseThrow(() -> new BusinessRuleException("Requested ticket tier not found on event"));
                if (tier.price() == null || tier.price().signum() < 0) {
                    throw new BusinessRuleException("Tier has invalid price");
                }
                if (tier.maxPerOrder() > 0 && req.quantity() > tier.maxPerOrder()) {
                    throw new BusinessRuleException("Quantity exceeds tier maxPerOrder");
                }
                if (tier.salesStart() != null && now.isBefore(tier.salesStart())) {
                    throw new BusinessRuleException("Tier sales have not started");
                }
                if (tier.salesEnd() != null && now.isAfter(tier.salesEnd())) {
                    throw new BusinessRuleException("Tier sales have ended");
                }
                String label = (tier.name() == null || tier.name().isBlank()) ? "STANDARD" : tier.name();
                resolved.add(new ResolvedLine(tier.id(), req.quantity(), tier.price(), label));
            } else {
                if (event.price() == null || event.price().signum() < 0) {
                    throw new BusinessRuleException("Event has incomplete booking information");
                }
                resolved.add(new ResolvedLine(event.id(), req.quantity(), event.price(), "STANDARD"));
            }
        }
        return resolved;
    }

    private record RequestedLine(UUID tierId, int quantity) {}
    private record ResolvedLine(UUID tierId, int quantity, BigDecimal unitPrice, String tierLabel) {}
}
