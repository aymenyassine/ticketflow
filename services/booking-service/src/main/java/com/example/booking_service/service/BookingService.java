package com.example.booking_service.service;

import com.example.booking_service.client.EventCatalogueFeignClient;
import com.example.booking_service.client.EventInventoryFeignClient;
import com.example.booking_service.client.ServiceTokenProvider;
import com.example.booking_service.client.dto.InventoryCommitRequest;
import com.example.booking_service.client.dto.InventoryHoldRequest;
import com.example.booking_service.client.dto.InventoryHoldView;
import com.example.booking_service.client.dto.EventView;
import com.example.booking_service.dto.*;
import com.example.booking_service.entities.*;
import com.example.booking_service.exceptions.*;
import com.example.booking_service.repos.*;
import feign.FeignException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class BookingService {
    private static final Logger log = LoggerFactory.getLogger(BookingService.class);
    public static final Duration HOLD_TTL = Duration.ofMinutes(15);

    private final BookingRepo bookings;
    private final SeatInventoryRepo seats;
    private final EventCatalogueFeignClient events;
    private final EventInventoryFeignClient inventory;
    private final ServiceTokenProvider serviceTokens;
    @Value("${ticketflow.booking.distributed-inventory:true}")
    private boolean distributedInventoryEnabled;

    public BookingService(BookingRepo bookings, SeatInventoryRepo seats,
            EventCatalogueFeignClient events, EventInventoryFeignClient inventory,
            ServiceTokenProvider serviceTokens) {
        this.bookings = bookings;
        this.seats = seats;
        this.events = events;
        this.inventory = inventory;
        this.serviceTokens = serviceTokens;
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
            Optional<Booking> existing = bookings.findByIdempotencyKeyAndCustomerId(idempotencyKey, ownerId);
            if (existing.isPresent()) {
                return BookingResponse.from(existing.get());
            }
        }

        List<RequestedLine> requestedLines = resolveRequestedLines(request);
        int totalQuantity = requestedLines.stream().mapToInt(RequestedLine::quantity).sum();
        if (totalQuantity < 1 || totalQuantity > 10)
            throw new BusinessRuleException("Quantity must be between 1 and 10");

        EventView event;
        try { event = events.getPublished(request.eventId()); }
        catch (FeignException.NotFound ex) { throw new ResourceNotFoundException("Published event", request.eventId()); }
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
            return createWithEventInventory(request, ownerId, event, resolvedLines, idempotencyKey);
        }

        SeatInventory inventory = seats.findById(event.id())
                .orElseGet(() -> new SeatInventory(event.id(), event.capacity()));
        inventory.reserve(totalQuantity);
        seats.saveAndFlush(inventory);

        ResolvedLine first = resolvedLines.get(0);
        Booking booking = new Booking(ownerId, event.id(), event.title(), totalQuantity,
                first.unitPrice(), idempotencyKey, now.plus(HOLD_TTL));
        for (ResolvedLine line : resolvedLines) {
            booking.addLine(event.id(), line.tierId(), null, line.quantity(),
                    line.unitPrice(), event.title(), line.tierLabel());
        }
        Booking saved = bookings.saveAndFlush(booking);
        return BookingResponse.from(saved);
    }

    private BookingResponse createWithEventInventory(CreateBookingRequest request, Long ownerId,
            EventView event, List<ResolvedLine> resolvedLines, String idempotencyKey) {
        UUID bookingId = UUID.randomUUID();
        String authorization = serviceTokens.authorizationHeader();
        String holdKeyBase = idempotencyKey == null ? "booking-" + bookingId : idempotencyKey;
        List<InventoryHoldView> holds = new ArrayList<>();
        try {
            for (int i = 0; i < resolvedLines.size(); i++) {
                ResolvedLine line = resolvedLines.get(i);
                InventoryHoldView hold = inventory.hold(event.id(), authorization,
                        holdKeyBase + "-line-" + i,
                        new InventoryHoldRequest(bookingId, line.tierId(), line.quantity()));
                holds.add(hold);
            }

            int quantity = holds.stream().mapToInt(InventoryHoldView::quantity).sum();
            Instant expiresAt = holds.stream().map(InventoryHoldView::expiresAt)
                    .filter(java.util.Objects::nonNull).min(Instant::compareTo).orElse(null);
            InventoryHoldView first = holds.getFirst();
            Booking booking = new Booking(bookingId, ownerId, event.id(), first.title(), quantity,
                    first.unitPrice(), idempotencyKey, expiresAt);
            for (int i = 0; i < holds.size(); i++) {
                InventoryHoldView hold = holds.get(i);
                ResolvedLine requested = resolvedLines.get(i);
                booking.addLine(hold.eventId(), hold.tierId(), hold.holdId(), hold.quantity(),
                        hold.unitPrice(), hold.title(), requested.tierLabel());
            }
            return BookingResponse.from(bookings.saveAndFlush(booking));
        } catch (RuntimeException failure) {
            releaseHolds(event.id(), authorization, holds);
            throw failure;
        }
    }

    private void releaseHolds(UUID eventId, String authorization, List<InventoryHoldView> holds) {
        for (InventoryHoldView hold : holds) {
            try {
                inventory.release(eventId, hold.holdId(), authorization);
            } catch (RuntimeException ex) {
                log.warn("Failed compensating inventory release eventId={} holdId={} error={}",
                        eventId, hold.holdId(), ex.getClass().getSimpleName());
            }
        }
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

    public BookingResponse cancel(UUID id, Long ownerId) {
        return cancel(id, ownerId, false);
    }

    public BookingResponse cancel(UUID id, Long ownerId, boolean distributedInventory) {
        Booking booking = find(id, ownerId);
        boolean hasDistributedHolds = distributedInventory && !booking.getLines().isEmpty()
                && booking.getLines().stream().anyMatch(line -> line.getInventoryHoldId() != null);
        if (hasDistributedHolds) {
            String authorization = serviceTokens.authorizationHeader();
            for (BookingLine line : booking.getLines()) {
                if (line.getInventoryHoldId() != null) {
                    inventory.release(line.getEventId(), line.getInventoryHoldId(), authorization);
                }
            }
        }
        booking.cancel();
        if (!hasDistributedHolds) {
            SeatInventory inventory = seats.findById(booking.getEventId())
                    .orElseThrow(() -> new BusinessRuleException("Seat inventory not found"));
            inventory.release(booking.getQuantity());
            seats.saveAndFlush(inventory);
        }
        return BookingResponse.from(bookings.saveAndFlush(booking));
    }

    public BookingSummaryResponse confirm(UUID id) {
        return confirm(id, null);
    }

    public BookingSummaryResponse confirm(UUID id, UUID paymentId) {
        Booking booking = bookings.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Booking", id));
        if (booking.isExpiredAt(Instant.now())) {
            throw new BusinessRuleException("Booking has expired");
        }
        if (!booking.getLines().isEmpty() && booking.getLines().stream()
                .anyMatch(line -> line.getInventoryHoldId() != null)) {
            if (paymentId == null) {
                throw new BusinessRuleException("A paymentId is required to commit the Event inventory hold");
            }
            String authorization = serviceTokens.authorizationHeader();
            for (BookingLine line : booking.getLines()) {
                if (line.getInventoryHoldId() != null) {
                    String commitKey = "booking-commit-" + booking.getId() + "-" + paymentId + "-" + line.getInventoryHoldId();
                    inventory.commit(line.getEventId(), line.getInventoryHoldId(), authorization, commitKey,
                            new InventoryCommitRequest(booking.getId(), paymentId));
                }
            }
        }
        booking.confirm();
        return BookingSummaryResponse.from(bookings.saveAndFlush(booking));
    }

    public BookingSummaryResponse expire(UUID id) {
        Booking booking = bookings.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Booking", id));
        booking.expire();
        if (booking.getLines().stream().noneMatch(line -> line.getInventoryHoldId() != null)) {
            seats.findById(booking.getEventId()).ifPresent(inventory -> {
                inventory.release(booking.getQuantity());
                seats.saveAndFlush(inventory);
            });
        }
        return BookingSummaryResponse.from(bookings.saveAndFlush(booking));
    }

    @Transactional(readOnly = true)
    public BookingSummaryResponse getPayable(UUID id) {
        Instant now = Instant.now();
        return bookings.findById(id)
                .filter(b -> b.getStatus() == BookingStatus.PENDING && !b.isExpiredAt(now))
                .map(BookingSummaryResponse::from)
                .orElseThrow(() -> new ResourceNotFoundException("Payable booking", id));
    }

    @Transactional(readOnly = true)
    public BookingSummaryResponse getConfirmed(UUID id) {
        return bookings.findById(id)
                .filter(b -> b.getStatus() == BookingStatus.CONFIRMED)
                .map(BookingSummaryResponse::from)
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
