package com.ticketflow.ticketservice;

import com.ticketflow.kafka.exceptions.InvalidEventException;
import java.util.*;

public record ConfirmedBookingView(UUID id, long customerId, UUID eventId, int quantity,
                                   String status, List<Line> lines) {
    public record Line(UUID id, UUID eventId, int quantity, String tierLabel) {
        public Line(UUID id, UUID eventId, int quantity) {
            this(id, eventId, quantity, null);
        }
    }

    List<UUID> seats(UUID booking, long customer, UUID event, int count) {
        if (!"CONFIRMED".equals(status) || !booking.equals(id) || customer != customerId ||
                !event.equals(eventId) || count != quantity || quantity < 1 || quantity > 10) {
            throw new InvalidEventException("Booking confirmation mismatch");
        }
        // Older Booking versions only provide an aggregate quantity.
        if (lines == null || lines.isEmpty()) return Collections.nCopies(quantity, null);
        var seen = new HashSet<UUID>();
        var seats = new ArrayList<UUID>();
        for (var line : lines) {
            if (line == null || line.id == null || !seen.add(line.id) || !event.equals(line.eventId)
                    || line.quantity < 1 || line.quantity > quantity - seats.size()) {
                throw new InvalidEventException("Invalid booking line");
            }
            seats.addAll(Collections.nCopies(line.quantity, line.id));
        }
        if (seats.size() != quantity) throw new InvalidEventException("Inconsistent line quantities");
        return seats;
    }
}
