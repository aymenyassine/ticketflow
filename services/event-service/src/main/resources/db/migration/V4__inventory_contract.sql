ALTER TABLE inventory_hold
    ADD COLUMN payment_id BINARY(16),
    ADD COLUMN event_title VARCHAR(255),
    MODIFY COLUMN status ENUM('HOLD','COMMITTED','RELEASED','EXPIRED','REVERSED') NOT NULL,
    MODIFY COLUMN idempotency_key VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    ADD INDEX ix_inventory_event_key (event_id, idempotency_key),
    ADD INDEX ix_inventory_tier_status (tier_id, status, expires_at),
    ADD INDEX ix_inventory_status_expiry (status, expires_at);

UPDATE inventory_hold h JOIN simple_events e ON e.id = h.event_id
SET h.event_title = e.title;

ALTER TABLE inventory_hold MODIFY COLUMN event_title VARCHAR(255) NOT NULL;

CREATE TABLE inventory_commit_request (
    request_key VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin PRIMARY KEY,
    hold_id BINARY(16) NOT NULL,
    FOREIGN KEY (hold_id) REFERENCES inventory_hold(id)
);

CREATE INDEX ix_event_outbox_pending ON outbox_event (sent_at, occurred_at_utc, event_id);
