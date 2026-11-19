CREATE TABLE inventory_hold (
    id           BINARY(16)     PRIMARY KEY,
    tier_id      BINARY(16)     NOT NULL,
    event_id     BINARY(16)     NOT NULL,
    booking_id   BINARY(16)     NOT NULL,
    idempotency_key VARCHAR(255) NOT NULL,
    quantity     INT            NOT NULL,
    price_snapshot DECIMAL(19,2) NOT NULL,
    status       ENUM('HOLD','COMMITTED','RELEASED','EXPIRED') NOT NULL,
    created_at   DATETIME(6)    NOT NULL,
    expires_at   DATETIME(6)    NOT NULL,
    resolved_at  DATETIME(6),
    version      BIGINT         NOT NULL DEFAULT 0,
    UNIQUE KEY uq_idempotency (idempotency_key, tier_id),
    FOREIGN KEY (tier_id)  REFERENCES ticket_tier(id),
    FOREIGN KEY (event_id) REFERENCES simple_events(id)
);
