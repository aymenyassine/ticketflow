CREATE TABLE outbox_events (
    event_id         BINARY(16)   NOT NULL PRIMARY KEY,
    event_type       VARCHAR(128) NOT NULL,
    version          INT          NOT NULL,
    occurred_at_utc  DATETIME(6)  NOT NULL,
    aggregate_id     BINARY(16)   NOT NULL,
    correlation_id   BINARY(16)   NOT NULL,
    payload_json     TEXT         NOT NULL,
    sent_at          DATETIME(6),
    retry_count      INT          NOT NULL DEFAULT 0,
    dead_lettered_at DATETIME(6),
    last_error       VARCHAR(500),
    KEY ix_outbox_pending (sent_at, dead_lettered_at, occurred_at_utc, event_id)
);

CREATE TABLE processed_payment_events (
    event_id     BINARY(16)   NOT NULL PRIMARY KEY,
    event_type   VARCHAR(128) NOT NULL,
    processed_at DATETIME(6)  NOT NULL
);
