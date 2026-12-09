CREATE TABLE payment_attempts (
    id                 BINARY(16)     PRIMARY KEY,
    booking_id         BINARY(16)     NOT NULL,
    customer_id        BIGINT         NOT NULL,
    amount             DECIMAL(19, 2) NOT NULL,
    currency           VARCHAR(3)     NOT NULL,
    status             VARCHAR(32)    NOT NULL,
    idempotency_key    VARCHAR(255)   NOT NULL,
    provider_reference VARCHAR(255),
    failure_reason     VARCHAR(500),
    created_at         TIMESTAMP(6)   NOT NULL,
    updated_at         TIMESTAMP(6)   NOT NULL,
    version            BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uq_payment_booking_idempotency UNIQUE (booking_id, idempotency_key)
);

CREATE INDEX idx_payment_attempts_booking ON payment_attempts (booking_id, created_at);
CREATE INDEX idx_payment_attempts_customer ON payment_attempts (customer_id, created_at);

CREATE TABLE refunds (
    id                 BINARY(16)     PRIMARY KEY,
    payment_attempt_id BINARY(16)     NOT NULL,
    amount             DECIMAL(19, 2) NOT NULL,
    currency           VARCHAR(3)     NOT NULL,
    reason             VARCHAR(500),
    status             VARCHAR(32)    NOT NULL,
    idempotency_key    VARCHAR(255)   NOT NULL,
    created_at         TIMESTAMP(6)   NOT NULL,
    updated_at         TIMESTAMP(6)   NOT NULL,
    version            BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uq_refund_attempt_idempotency UNIQUE (payment_attempt_id, idempotency_key),
    CONSTRAINT fk_refund_payment_attempt FOREIGN KEY (payment_attempt_id) REFERENCES payment_attempts (id)
);

CREATE INDEX idx_refunds_attempt ON refunds (payment_attempt_id, created_at);

CREATE TABLE payment_webhook_deliveries (
    provider_event_id VARCHAR(255) PRIMARY KEY,
    payment_id        BINARY(16)   NOT NULL,
    status            VARCHAR(32)  NOT NULL,
    payload_hash      VARCHAR(128) NOT NULL,
    received_at       TIMESTAMP(6) NOT NULL
);

CREATE TABLE payment_outbox_events (
    event_id        BINARY(16)   PRIMARY KEY,
    event_type      VARCHAR(128) NOT NULL,
    version         INT          NOT NULL,
    occurred_at_utc TIMESTAMP(6) NOT NULL,
    aggregate_id    BINARY(16)   NOT NULL,
    correlation_id  BINARY(16)   NOT NULL,
    payload_json    TEXT         NOT NULL,
    sent_at         TIMESTAMP(6)
);

CREATE INDEX idx_payment_outbox_pending ON payment_outbox_events (sent_at, occurred_at_utc);
