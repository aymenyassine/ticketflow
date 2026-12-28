package com.ticketflow.paymentservice.service;

import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Claim runs in the caller's local transaction, before the business effect. */
@Component
public final class ProcessedSagaEventClaim {
    private final JdbcTemplate jdbc;

    public ProcessedSagaEventClaim(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public boolean claim(UUID eventId, String eventType) {
        byte[] key = bytes(eventId);
        try {
            jdbc.update("INSERT INTO payment_processed_events (event_id, event_type, processed_at) VALUES (?, ?, ?)",
                    key, eventType, Timestamp.from(Instant.now()));
            return true;
        } catch (DuplicateKeyException duplicate) {
            Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM payment_processed_events WHERE event_id = ?",
                    Integer.class, key);
            if (count != null && count == 1) return false;
            throw duplicate;
        }
    }

    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}
