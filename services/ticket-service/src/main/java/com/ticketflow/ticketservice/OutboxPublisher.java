package com.ticketflow.ticketservice;

import com.ticketflow.kafka.constants.KafkaTopics;
import com.ticketflow.kafka.consumer.DomainEventReader;
import com.ticketflow.kafka.producer.DomainEventPublisher;
import java.util.concurrent.TimeUnit;
import org.slf4j.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class OutboxPublisher {
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final DomainEventPublisher publisher;
    private final DomainEventReader reader;
    private final KafkaTemplate<String, String> kafka;

    OutboxPublisher(JdbcTemplate db, TransactionTemplate tx, DomainEventPublisher publisher,
                    DomainEventReader reader, KafkaTemplate<String, String> kafka) {
        this.db = db;
        this.tx = tx;
        this.publisher = publisher;
        this.reader = reader;
        this.kafka = kafka;
    }

    private record Pending(String id, String ticket, String body, int attempts) {}

    @Scheduled(fixedDelayString = "${ticketflow.ticket.outbox-delay:PT1S}",
               initialDelayString = "${ticketflow.ticket.outbox-delay:PT1S}")
    public void publishPending() {
        for (int i = 0; i < 50; i++) {
            if (!Boolean.TRUE.equals(tx.execute(status -> sendOne()))) break;
        }
    }

    private boolean sendOne() {
        var rows = db.query("""
                SELECT event_id,ticket_id,envelope,attempts FROM ticket_outbox
                WHERE sent_at IS NULL AND dead_lettered_at IS NULL
                ORDER BY attempts,event_id LIMIT 1 FOR UPDATE SKIP LOCKED
                """, (rs, n) -> new Pending(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4)));
        if (rows.isEmpty()) return false;
        Pending row = rows.getFirst();
        boolean dead = row.attempts >= 5;
        try {
            var result = dead ? kafka.send(KafkaTopics.TICKET + ".dlq", row.ticket, row.body)
                    : publisher.publish(KafkaTopics.TICKET, reader.read(row.body));
            result.get(8, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception ex) {
            log.warn("Outbox publication failed eventId={} dlq={}", row.id, dead);
            db.update("UPDATE ticket_outbox SET attempts=attempts+1 WHERE event_id=?", row.id);
            return false;
        }
        db.update(dead ? "UPDATE ticket_outbox SET dead_lettered_at=CURRENT_TIMESTAMP WHERE event_id=?"
                : "UPDATE ticket_outbox SET sent_at=CURRENT_TIMESTAMP WHERE event_id=?", row.id);
        return true;
    }
}
