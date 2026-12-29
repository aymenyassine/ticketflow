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

    public record Usage(UUID bookingId, boolean anyUsed, int usedCount) {}

    public Usage usage(UUID booking) {
        int count = tickets.used(booking);
        return new Usage(booking, count > 0, count);
    }
}
