package com.example.booking_service.service;

import com.example.booking_service.client.EventInventoryFeignClient;
import com.example.booking_service.client.ServiceTokenProvider;
import com.example.booking_service.client.dto.InventoryCommitRequest;
import com.example.booking_service.client.dto.InventoryHoldRequest;
import com.example.booking_service.client.dto.InventoryHoldView;
import com.example.booking_service.entities.Booking;
import com.example.booking_service.entities.BookingLine;
import com.example.booking_service.entities.HoldReference;
import com.example.booking_service.entities.HoldState;
import com.example.booking_service.exceptions.BusinessRuleException;
import com.example.booking_service.exceptions.ServiceTokenUnavailableException;
import com.example.booking_service.repos.BookingRepo;
import com.example.booking_service.repos.HoldReferenceRepo;
import feign.FeignException;
import feign.RetryableException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Keeps track of Event holds and gives back the ones Booking does not use.
 * Remote calls always run outside database transactions.
 */
@Service
public class InventoryCompensationService {
    private static final Logger log = LoggerFactory.getLogger(InventoryCompensationService.class);

    /** From here on a failure is an incident; only a release that cannot concern a payment is abandoned. */
    public static final int MAX_ATTEMPTS = 20;
    static final Duration CREATION_LEASE = Duration.ofMinutes(2);
    static final Duration CONFIRMATION_LEASE = Duration.ofMinutes(1);
    private static final Duration FIRST_BACKOFF = Duration.ofSeconds(30);
    private static final Duration MAX_BACKOFF = Duration.ofMinutes(10);
    /** Leaves time for a timed-out hold request to finish on Event's side before it is looked up. */
    private static final Duration UNKNOWN_HOLD_DELAY = Duration.ofSeconds(10);
    /** Replaying a hold may create it, so stop well before giving up on an unknown one. */
    private static final Duration REPLAY_WINDOW = Duration.ofMinutes(10);
    private static final Duration EVENT_HOLD_TTL = Duration.ofMinutes(15);
    private static final Duration EXPIRY_MARGIN = Duration.ofMinutes(1);
    private static final Set<Integer> HOLD_REFUSED = Set.of(400, 401, 403, 404, 409);
    private static final String RELEASE_CONFLICT = "HTTP_409";

    private final HoldReferenceRepo references;
    private final BookingRepo bookings;
    private final EventInventoryFeignClient inventory;
    private final ServiceTokenProvider serviceTokens;
    private final TransactionOperations tx;

    public InventoryCompensationService(HoldReferenceRepo references, BookingRepo bookings,
            EventInventoryFeignClient inventory, ServiceTokenProvider serviceTokens, TransactionOperations tx) {
        this.references = references;
        this.bookings = bookings;
        this.inventory = inventory;
        this.serviceTokens = serviceTokens;
        this.tx = tx;
    }

    public record HoldIntent(UUID tierId, int quantity) {}

    /** Commits one reference per line before Event is called. */
    public List<HoldReference> registerIntents(UUID bookingId, UUID eventId, List<HoldIntent> lines) {
        Instant now = now();
        List<HoldReference> intents = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            intents.add(new HoldReference(bookingId, i, eventId, lines.get(i).tierId(), lines.get(i).quantity(),
                    "booking-" + bookingId + "-line-" + i, now, now.plus(CREATION_LEASE)));
        }
        tx.executeWithoutResult(status -> references.saveAllAndFlush(intents));
        return intents;
    }

    /** Joins the transaction that saves the booking. Fails if the job already took a line back. */
    public void attachToBooking(UUID bookingId, List<InventoryHoldView> holds) {
        List<HoldReference> lines = references.findByBookingIdOrderByLineNo(bookingId);
        if (lines.size() != holds.size()
                || lines.stream().anyMatch(line -> line.getState() != HoldState.REQUESTED))
            throw new BusinessRuleException("Booking took too long to complete. Please try again.");
        Instant now = now();
        for (int i = 0; i < lines.size(); i++) {
            lines.get(i).recordHold(holds.get(i).holdId(), holds.get(i).expiresAt());
            lines.get(i).moveTo(HoldState.HELD, null, now);
        }
        references.saveAllAndFlush(lines);
    }

    /**
     * Gives back the holds of a creation that failed. Only REQUESTED lines are touched: if the booking was
     * in fact saved, its lines are HELD and stay untouched. Never throws, so the original failure survives.
     */
    public void compensateCreation(UUID bookingId, List<InventoryHoldView> known, RuntimeException failure) {
        try {
            tx.executeWithoutResult(status -> {
                Instant now = now();
                List<HoldReference> lines = references.findByBookingIdOrderByLineNo(bookingId);
                for (int i = 0; i < lines.size(); i++) {
                    HoldReference line = lines.get(i);
                    if (line.getState() != HoldState.REQUESTED) continue;
                    if (i < known.size()) {
                        line.recordHold(known.get(i).holdId(), known.get(i).expiresAt());
                        line.moveTo(HoldState.RELEASE_PENDING, now, now);
                    } else if (i == known.size()) {
                        if (holdWasRefused(failure)) line.moveTo(HoldState.REJECTED, null, now);
                        else line.moveTo(HoldState.RELEASE_PENDING, now.plus(UNKNOWN_HOLD_DELAY), now);
                        line.recordError(errorCode(failure));
                    } else {
                        line.moveTo(HoldState.REJECTED, null, now);
                    }
                }
                references.saveAllAndFlush(lines);
            });
        } catch (RuntimeException ex) {
            // The lines stay REQUESTED and the job resumes them after their lease.
            log.warn("Hold compensation not recorded bookingId={} error={}", bookingId, ex.getClass().getSimpleName());
            return;
        }
        releaseNow(bookingId);
    }

    /** Lines of a booking, rebuilt from its snapshots when it predates hold references. */
    List<HoldReference> references(Booking booking) {
        List<HoldReference> lines = references.findByBookingIdOrderByLineNo(booking.getId());
        if (!lines.isEmpty()) return lines;
        Instant now = now();
        List<HoldReference> legacy = new ArrayList<>();
        for (BookingLine line : booking.getLines()) {
            if (line.getInventoryHoldId() != null)
                legacy.add(HoldReference.legacy(booking.getId(), legacy.size(), line, booking.getExpiresAt(), now));
        }
        return legacy.isEmpty() ? legacy : references.saveAllAndFlush(legacy);
    }

    List<HoldState> savedStates(UUID bookingId) {
        return references.findByBookingIdOrderByLineNo(bookingId).stream().map(HoldReference::getState).toList();
    }

    /** Joins the transaction that cancels or expires the booking; call releaseNow once it has committed. */
    void requestRelease(Booking booking) {
        List<HoldReference> lines = references(booking);
        Instant now = now();
        for (HoldReference line : lines) line.moveTo(HoldState.RELEASE_PENDING, now, now);
        references.saveAllAndFlush(lines);
    }

    /** Joins the transaction that records the payment. */
    List<HoldReference> requestCommit(Booking booking) {
        List<HoldReference> lines = references(booking);
        Instant now = now();
        for (HoldReference line : lines) {
            if (line.getState() == HoldState.COMMITTING) line.postpone(now.plus(CONFIRMATION_LEASE), now);
            else line.moveTo(HoldState.COMMITTING, now.plus(CONFIRMATION_LEASE), now);
        }
        references.saveAllAndFlush(lines);
        return lines;
    }

    void markCommitted(Booking booking) {
        List<HoldReference> lines = references(booking);
        Instant now = now();
        for (HoldReference line : lines) line.moveTo(HoldState.COMMITTED, null, now);
        references.saveAllAndFlush(lines);
    }

    /** Takes the next confirmation attempt, however long Event is down. Empty when another instance has it. */
    List<HoldReference> claimConfirmation(UUID bookingId, Instant now) {
        try {
            return tx.execute(status -> {
                List<HoldReference> lines = references.findByBookingIdOrderByLineNo(bookingId);
                if (lines.stream().anyMatch(line -> line.getState() != HoldState.COMMITTING || !isDue(line, now)))
                    return List.<HoldReference>of();
                for (HoldReference line : lines)
                    line.claim(now.plus(max(CONFIRMATION_LEASE, backoff(line.getAttempts() + 1))), now);
                references.saveAllAndFlush(lines);
                if (lines.stream().anyMatch(line -> line.getAttempts() == MAX_ATTEMPTS))
                    log.error("Hold confirmation still failing after {} attempts bookingId={} lastErrors={}", MAX_ATTEMPTS,
                            bookingId, lines.stream().map(HoldReference::getLastError).toList());
                return lines;
            });
        } catch (ConcurrencyFailureException taken) {
            return List.of();
        }
    }

    void recordCommitFailure(HoldReference line, RuntimeException failure) {
        update(line.getId(), HoldState.COMMITTING, current -> current.recordError(errorCode(failure)));
    }

    /** First release attempt, right after commit. The job takes over at the first transient error. */
    public void releaseNow(UUID bookingId) {
        try {
            for (HoldReference line : references.findByBookingIdOrderByLineNo(bookingId)) {
                if (line.getState() == HoldState.RELEASE_PENDING && !retry(line.getId(), now())) return;
            }
        } catch (RuntimeException ex) {
            log.warn("Hold release deferred bookingId={} error={}", bookingId, ex.getClass().getSimpleName());
        }
    }

    /** Resumes one due release. Returns false when Event should not be called again right away. */
    public boolean retry(UUID referenceId, Instant now) {
        HoldReference line = claimRelease(referenceId, now);
        if (line == null) return true;
        if (line.getHoldId() == null && now.isAfter(line.getCreatedAt().plus(REPLAY_WINDOW))) {
            awaitUnknownHoldExpiry(line, now);
            return true;
        }
        String authorization = null;
        try {
            authorization = serviceTokens.authorizationHeader();
            UUID holdId = line.getHoldId();
            if (holdId == null) {
                holdId = findUnknownHold(line, authorization, now);
                if (holdId == null) return true;
            }
            release(line, holdId, authorization);
            update(referenceId, HoldState.RELEASE_PENDING, current -> current.moveTo(HoldState.RELEASED, null, now));
            return true;
        } catch (RuntimeException failure) {
            renewTokenIfRefused(authorization, failure);
            postponeOrExpire(referenceId, failure, now);
            return false;
        }
    }

    private HoldReference claimRelease(UUID referenceId, Instant now) {
        try {
            return tx.execute(status -> {
                HoldReference line = references.findById(referenceId).orElse(null);
                if (line == null || !isDue(line, now)) return null;
                if (line.getState() == HoldState.REQUESTED) line.moveTo(HoldState.RELEASE_PENDING, now, now);
                if (line.getState() != HoldState.RELEASE_PENDING) return null;
                // Seats that may have been sold are only given back by Booking: Event never expires them.
                boolean paid = confirmationPayment(line.getBookingId()) != null;
                boolean exhausted = !paid && line.getAttempts() >= MAX_ATTEMPTS;
                if (exhausted) line.fail(now);
                else line.claim(now.plus(backoff(line.getAttempts() + 1)), now);
                references.saveAndFlush(line);
                if (exhausted) log.error("Hold release abandoned after {} attempts bookingId={} line={} lastError={}",
                        MAX_ATTEMPTS, line.getBookingId(), line.getLineNo(), line.getLastError());
                else if (paid && line.getAttempts() == MAX_ATTEMPTS)
                    log.error("Hold release still failing after {} attempts bookingId={} line={} lastError={}",
                            MAX_ATTEMPTS, line.getBookingId(), line.getLineNo(), line.getLastError());
                return exhausted ? null : line;
            });
        } catch (ConcurrencyFailureException taken) {
            return null;
        }
    }

    /** Too late to look the hold up without risking a new one: wait until it has surely expired. Needs no call. */
    private void awaitUnknownHoldExpiry(HoldReference line, Instant now) {
        Instant surelyExpired = line.getCreatedAt().plus(REPLAY_WINDOW).plus(EVENT_HOLD_TTL).plus(EXPIRY_MARGIN);
        update(line.getId(), HoldState.RELEASE_PENDING, current -> {
            if (now.isBefore(surelyExpired)) current.postpone(surelyExpired, now);
            else current.moveTo(HoldState.EXPIRED, null, now);
        });
    }

    /** Replaying the same key and body returns the original hold. Null when Event has none. */
    private UUID findUnknownHold(HoldReference line, String authorization, Instant now) {
        InventoryHoldView hold;
        try {
            hold = inventory.hold(line.getEventId(), authorization, line.getHoldKey(),
                    new InventoryHoldRequest(line.getBookingId(), line.getTierId(), line.getQuantity()));
        } catch (RuntimeException failure) {
            int status = httpStatus(failure).orElse(0);
            if (status != 404 && status != 409) throw failure;
            update(line.getId(), HoldState.RELEASE_PENDING,
                    current -> current.moveTo(HoldState.REJECTED, null, now));
            return null;
        }
        if (hold == null || hold.holdId() == null) throw new IllegalStateException("Event returned an incomplete hold");
        update(line.getId(), HoldState.RELEASE_PENDING,
                current -> current.recordHold(hold.holdId(), hold.expiresAt()));
        return hold.holdId();
    }

    private void release(HoldReference line, UUID holdId, String authorization) {
        try {
            inventory.release(line.getEventId(), holdId, authorization);
        } catch (RuntimeException failure) {
            int status = httpStatus(failure).orElse(0);
            if (status == 404) {
                log.warn("Hold unknown to Event bookingId={} line={}", line.getBookingId(), line.getLineNo());
                return;
            }
            UUID paymentId = status == 409 ? confirmationPayment(line.getBookingId()) : null;
            if (paymentId == null) throw failure;
            // This line was committed before the confirmation was abandoned.
            inventory.reverseCommit(line.getEventId(), holdId, authorization,
                    new InventoryCommitRequest(line.getBookingId(), paymentId));
        }
    }

    private void postponeOrExpire(UUID referenceId, RuntimeException failure, Instant now) {
        String code = errorCode(failure);
        update(referenceId, HoldState.RELEASE_PENDING, line -> {
            // A 409 means Event may consider the seats sold: time alone never settles that case.
            boolean mayBeCommitted = code.equals(RELEASE_CONFLICT) || RELEASE_CONFLICT.equals(line.getLastError())
                    || confirmationPayment(line.getBookingId()) != null;
            if (!RELEASE_CONFLICT.equals(line.getLastError())) line.recordError(code);
            if (!mayBeCommitted && line.getHoldExpiresAt() != null
                    && now.isAfter(line.getHoldExpiresAt().plus(EXPIRY_MARGIN))) {
                line.moveTo(HoldState.EXPIRED, null, now);
            }
        });
        log.warn("Hold release deferred referenceId={} error={}", referenceId, code);
    }

    private UUID confirmationPayment(UUID bookingId) {
        return bookings.findById(bookingId).map(Booking::getConfirmationPaymentId).orElse(null);
    }

    /** Applies a result unless another instance already settled the line. */
    private void update(UUID referenceId, HoldState expected, Consumer<HoldReference> change) {
        try {
            tx.executeWithoutResult(status -> references.findById(referenceId)
                    .filter(line -> line.getState() == expected)
                    .ifPresent(line -> {
                        change.accept(line);
                        references.saveAndFlush(line);
                    }));
        } catch (ConcurrencyFailureException settled) {
            log.debug("Hold reference already updated referenceId={}", referenceId);
        }
    }

    private static boolean isDue(HoldReference line, Instant now) {
        return line.getNextAttemptAt() != null && !line.getNextAttemptAt().isAfter(now);
    }

    private static Duration backoff(int attempt) {
        return min(FIRST_BACKOFF.multipliedBy(1L << Math.min(attempt - 1, 10)), MAX_BACKOFF);
    }

    private static Duration min(Duration a, Duration b) { return a.compareTo(b) < 0 ? a : b; }
    private static Duration max(Duration a, Duration b) { return a.compareTo(b) > 0 ? a : b; }

    /** Same precision as the database, so a stored "due now" is never in the future when read back. */
    static Instant now() { return Instant.now().truncatedTo(ChronoUnit.MICROS); }

    private static boolean holdWasRefused(Throwable failure) {
        return HOLD_REFUSED.contains(httpStatus(failure).orElse(0))
                || hasCause(failure, CallNotPermittedException.class);
    }

    /** HTTP status of a Feign failure, including when the circuit breaker wrapped it. */
    static OptionalInt httpStatus(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof FeignException feign && feign.status() > 0) return OptionalInt.of(feign.status());
        }
        return OptionalInt.empty();
    }

    /** A 401 means Event no longer accepts the cached token, for instance after a key rotation. */
    void renewTokenIfRefused(String authorization, RuntimeException failure) {
        if (httpStatus(failure).orElse(0) == 401) serviceTokens.invalidate(authorization);
    }

    /** Event refusing the service token is an internal fault: the client's own token is not in question. */
    static RuntimeException hideTokenRefusal(RuntimeException failure) {
        int status = httpStatus(failure).orElse(0);
        return status == 401 || status == 403 ? new ServiceTokenUnavailableException() : failure;
    }

    /** Short code for the database and logs; exception messages may contain URLs or tokens. */
    static String errorCode(Throwable failure) {
        if (hasCause(failure, ServiceTokenUnavailableException.class)) return "TOKEN_UNAVAILABLE";
        if (hasCause(failure, CallNotPermittedException.class)) return "CIRCUIT_OPEN";
        OptionalInt status = httpStatus(failure);
        if (status.isPresent()) return "HTTP_" + status.getAsInt();
        if (hasCause(failure, TimeoutException.class) || hasCause(failure, RetryableException.class)) return "TIMEOUT";
        return "UNEXPECTED";
    }

    private static boolean hasCause(Throwable failure, Class<? extends Throwable> type) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) return true;
        }
        return false;
    }
}
