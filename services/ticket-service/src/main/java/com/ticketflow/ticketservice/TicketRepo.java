package com.ticketflow.ticketservice;

import com.ticketflow.kafka.model.DomainEvent;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class TicketRepo {
    private final JdbcTemplate db;
    private final JsonMapper json;

    TicketRepo(JdbcTemplate db, JsonMapper json) {
        this.db = db;
        this.json = json;
    }

    // The upsert takes an exclusive lock even when the reservation has no tickets yet.
    boolean claim(UUID booking, UUID message, boolean cancellation) {
        String id = booking.toString();
        db.update("""
                INSERT INTO ticket_booking (booking_id) VALUES (?)
                ON DUPLICATE KEY UPDATE booking_id = booking_id
                """, id);
        String sql = cancellation
                ? "UPDATE ticket_booking SET cancelled_event=? WHERE booking_id=? AND cancelled_event IS NULL"
                : """
                  UPDATE ticket_booking SET confirmed_event=? WHERE booking_id=?
                  AND confirmed_event IS NULL AND cancelled_event IS NULL
                  """;
        return db.update(sql, message.toString(), id) == 1;
    }

    boolean alreadyHandled(UUID booking) {
        return db.queryForObject("SELECT count(*) FROM ticket_booking WHERE booking_id=?",
                Integer.class, booking.toString()) > 0;
    }

    void insert(Ticket ticket, int seat, String hash, DomainEvent<TicketIssuedEvent> event) {
        db.update("""
                INSERT INTO ticket (id,booking_id,booking_line_id,seat_no,customer_id,event_id,code_hash,status,issued_at)
                VALUES (?,?,?,?,?,?,?,'VALID',?)
                """, ticket.id().toString(), ticket.bookingId().toString(), Objects.toString(ticket.bookingLineId(), null),
                seat, ticket.customerId(), ticket.eventId().toString(), hash, Timestamp.from(ticket.issuedAt()));
        db.update("INSERT INTO ticket_outbox (event_id,ticket_id,envelope) VALUES (?,?,?)",
                event.eventId().toString(), ticket.id().toString(), json.writeValueAsString(event));
    }

    void cancel(UUID id) {
        db.update("UPDATE ticket SET status='CANCELLED' WHERE booking_id=? AND status='VALID'", id.toString());
    }

    List<Ticket> byBooking(UUID bookingId) {
        return db.query("SELECT * FROM ticket WHERE booking_id=? ORDER BY seat_no", this::map, bookingId.toString());
    }

    int cancelSpecific(UUID bookingId, List<UUID> ticketIds) {
        if (ticketIds.isEmpty()) return 0;
        String placeholders = String.join(",", Collections.nCopies(ticketIds.size(), "?"));
        List<Object> params = new ArrayList<>();
        params.add(bookingId.toString());
        for (UUID id : ticketIds) {
            params.add(id.toString());
        }
        return db.update(
                "UPDATE ticket SET status='CANCELLED' WHERE booking_id=? AND status='VALID' AND id IN (" + placeholders + ")",
                params.toArray());
    }

    int countValid(UUID bookingId) {
        Integer count = db.queryForObject("SELECT count(*) FROM ticket WHERE booking_id=? AND status='VALID'",
                Integer.class, bookingId.toString());
        return count == null ? 0 : count;
    }

    int used(UUID id) {
        return db.queryForObject("SELECT count(*) FROM ticket WHERE booking_id=? AND status='USED'",
                Integer.class, id.toString());
    }

    List<Ticket> byCustomer(long owner) {
        return db.query("SELECT * FROM ticket WHERE customer_id=? ORDER BY issued_at DESC, seat_no", this::map, owner);
    }

    Optional<Ticket> byHash(String hash) {
        return db.query("SELECT * FROM ticket WHERE code_hash=?", this::map, hash).stream().findFirst();
    }

    boolean use(UUID id, Instant time) {
        return db.update("UPDATE ticket SET status='USED', used_at=? WHERE id=? AND status='VALID'",
                Timestamp.from(time), id.toString()) == 1;
    }

    private Ticket map(ResultSet rs, int row) throws SQLException {
        String line = rs.getString("booking_line_id");
        Timestamp used = rs.getTimestamp("used_at");
        return new Ticket(UUID.fromString(rs.getString("id")), UUID.fromString(rs.getString("booking_id")),
                line == null ? null : UUID.fromString(line), rs.getLong("customer_id"),
                UUID.fromString(rs.getString("event_id")), TicketStatus.valueOf(rs.getString("status")),
                rs.getTimestamp("issued_at").toInstant(), used == null ? null : used.toInstant());
    }
}
