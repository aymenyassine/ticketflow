package com.example.booking_service.service;

import com.example.booking_service.client.EventCatalogueFeignClient;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class BookingService {
    public static final Duration HOLD_TTL = Duration.ofMinutes(15);

    private final BookingRepo bookings;
    private final SeatInventoryRepo seats;
    private final EventCatalogueFeignClient events;

    public BookingService(BookingRepo bookings, SeatInventoryRepo seats,
            EventCatalogueFeignClient events) {
        this.bookings = bookings;
        this.seats = seats;
        this.events = events;
    }

    public BookingResponse create(BookingRequest request, Long ownerId) {
        return create(new CreateBookingRequest(
                request.customerId(), request.eventId(), null, request.quantity(), null, null), ownerId);
    }

    public BookingResponse create(CreateBookingRequest request, Long ownerId) {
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
        Booking booking = find(id, ownerId);
        booking.cancel();
        SeatInventory inventory = seats.findById(booking.getEventId())
                .orElseThrow(() -> new BusinessRuleException("Seat inventory not found"));
        inventory.release(booking.getQuantity());
        seats.saveAndFlush(inventory);
        return BookingResponse.from(bookings.saveAndFlush(booking));
    }

    public BookingSummaryResponse confirm(UUID id) {
        Booking booking = bookings.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Booking", id));
        if (booking.isExpiredAt(Instant.now())) {
            throw new BusinessRuleException("Booking has expired");
        }
        booking.confirm();
        return BookingSummaryResponse.from(bookings.saveAndFlush(booking));
    }

    public BookingSummaryResponse expire(UUID id) {
        Booking booking = bookings.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Booking", id));
        booking.expire();
        seats.findById(booking.getEventId()).ifPresent(inventory -> {
            inventory.release(booking.getQuantity());
            seats.saveAndFlush(inventory);
        });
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
