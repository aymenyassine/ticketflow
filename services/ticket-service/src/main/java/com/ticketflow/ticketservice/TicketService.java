package com.ticketflow.ticketservice;

import com.ticketflow.kafka.model.DomainEvent;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TicketService {
    private final TicketRepo tickets;
    private final TicketCodes codes;

    TicketService(TicketRepo tickets, TicketCodes codes) {
        this.tickets = tickets;
        this.codes = codes;
    }

    @Transactional
    public void issue(UUID message, UUID correlation, ConfirmedBookingView booking, List<UUID> seats) {
        if (seats.size() != booking.quantity() || !"CONFIRMED".equals(booking.status()))
            throw new IllegalArgumentException("Expected one ticket per confirmed seat");
        if (!tickets.claim(booking.id(), message, false)) return;
        Map<UUID, String> lineTiers = new HashMap<>();
        if (booking.lines() != null) {
            for (var line : booking.lines()) {
                if (line.id() != null && line.tierLabel() != null && !line.tierLabel().isBlank()) {
                    lineTiers.put(line.id(), line.tierLabel());
                }
            }
        }
        Instant now = Instant.now();
        for (int i = 0; i < seats.size(); i++) {
            UUID id = UUID.randomUUID();
            UUID lineId = seats.get(i);
            var ticket = new Ticket(id, booking.id(), lineId, booking.customerId(), booking.eventId(),
                    TicketStatus.VALID, now, null);
            var payload = new TicketIssuedEvent(
                    id, booking.id(), booking.customerId(), booking.eventId(),
                    i + 1, lineTiers.get(lineId), booking.quantity());
            tickets.insert(ticket, i + 1, codes.hash(codes.code(id)),
                    DomainEvent.create("TicketIssued", id, correlation, payload));
        }
    }

    @Transactional
    public void cancel(UUID message, UUID booking) {
        if (tickets.claim(booking, message, true)) tickets.cancel(booking);
    }

    public record PersonalTicket(UUID id, UUID bookingId, UUID eventId, Instant issuedAt,
                                 TicketStatus status, String code) {
        @Override public String toString() { return "PersonalTicket[id=" + id + "]"; }
    }

    public List<PersonalTicket> mine(long owner) {
        return tickets.byCustomer(owner).stream().map(t -> new PersonalTicket(t.id(), t.bookingId(),
                t.eventId(), t.issuedAt(), t.status(), t.status() == TicketStatus.VALID ? codes.code(t.id()) : null))
                .toList();
    }

    public record Verification(UUID ticketId, Instant usedAt) {}

    @Transactional
    public Verification verify(String code, Collection<?> events) {
        if (events == null || events.isEmpty()) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        Ticket ticket = tickets.byHash(codes.hash(code))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!events.contains(ticket.eventId().toString())) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        if (!tickets.use(ticket.id(), now)) throw new ResponseStatusException(HttpStatus.CONFLICT);
        return new Verification(ticket.id(), now);
    }

    public record CancelTicketsRequest(List<UUID> ticketIds) {}
    public record CancelledTicket(UUID ticketId, UUID bookingLineId) {}
    public record CancelTicketsResult(UUID bookingId, List<CancelledTicket> cancelledTickets, int remainingValidCount) {}

    @Transactional
    public CancelTicketsResult cancelTickets(UUID bookingId, List<UUID> ticketIds) {
        if (ticketIds == null || ticketIds.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ticketIds must not be empty");
        }
        List<Ticket> all = tickets.byBooking(bookingId);
        if (all.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No tickets found for booking");
        }
        Map<UUID, Ticket> byId = new HashMap<>();
        for (Ticket ticket : all) {
            byId.put(ticket.id(), ticket);
        }
        List<UUID> distinctIds = ticketIds.stream().filter(Objects::nonNull).distinct().toList();
        if (distinctIds.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ticketIds must not be empty");
        }
        List<Ticket> toCancel = new ArrayList<>();
        for (UUID tid : distinctIds) {
            Ticket ticket = byId.get(tid);
            if (ticket == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ticket does not belong to this booking: " + tid);
            }
            if (ticket.status() == TicketStatus.USED) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "A used ticket cannot be cancelled: " + tid);
            }
            if (ticket.status() == TicketStatus.VALID) {
                toCancel.add(ticket);
            }
        }
        if (!toCancel.isEmpty()) {
            tickets.cancelSpecific(bookingId, toCancel.stream().map(Ticket::id).toList());
        }
        int remainingValid = tickets.countValid(bookingId);
        List<CancelledTicket> cancelled = toCancel.stream()
                .map(t -> new CancelledTicket(t.id(), t.bookingLineId()))
                .toList();
        return new CancelTicketsResult(bookingId, cancelled, remainingValid);
    }

    public record Usage(UUID bookingId, boolean anyUsed, int usedCount) {}

    public Usage usage(UUID booking) {
        int count = tickets.used(booking);
        return new Usage(booking, count > 0, count);
    }
}
