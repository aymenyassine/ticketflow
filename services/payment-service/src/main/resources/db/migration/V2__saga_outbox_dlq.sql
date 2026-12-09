ALTER TABLE payment_outbox_events ADD COLUMN retry_count INT NOT NULL DEFAULT 0;
ALTER TABLE payment_outbox_events ADD COLUMN dead_lettered_at TIMESTAMP(6);
ALTER TABLE payment_outbox_events ADD COLUMN last_error VARCHAR(500);

CREATE TABLE payment_processed_events (
    event_id     BINARY(16)   PRIMARY KEY,
    event_type   VARCHAR(128) NOT NULL,
    processed_at TIMESTAMP(6) NOT NULL
);
