CREATE TABLE venue (
    id BINARY(16) PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    city VARCHAR(255) NOT NULL,
    address VARCHAR(255)
);

CREATE TABLE category (
    id BINARY(16) PRIMARY KEY,
    name VARCHAR(255) NOT NULL
);

ALTER TABLE simple_events
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN modified_at DATETIME(6),
    ADD COLUMN ends_at DATETIME(6),
    ADD COLUMN catalogue_enabled BIT NOT NULL DEFAULT 0,
    ADD COLUMN catalogue_venue_id BINARY(16),
    ADD COLUMN category_id BINARY(16),
    ADD FOREIGN KEY (catalogue_venue_id) REFERENCES venue(id),
    ADD FOREIGN KEY (category_id) REFERENCES category(id),
    ADD INDEX event_schedule (catalogue_venue_id, status, starts_at, ends_at);

CREATE TABLE ticket_tier (
    id BINARY(16) PRIMARY KEY,
    event_id BINARY(16) NOT NULL,
    name VARCHAR(100) NOT NULL,
    price DECIMAL(19,2) NOT NULL,
    capacity INT NOT NULL,
    max_per_order INT NOT NULL,
    sales_start DATETIME(6) NOT NULL,
    sales_end DATETIME(6) NOT NULL,
    active BIT NOT NULL,
    FOREIGN KEY (event_id) REFERENCES simple_events(id),
    CHECK (price >= 0 AND capacity > 0 AND max_per_order BETWEEN 1 AND capacity),
    CHECK (sales_start < sales_end)
);

CREATE TABLE event_audit (
    id BINARY(16) PRIMARY KEY,
    event_id BINARY(16) NOT NULL,
    actor VARCHAR(255) NOT NULL,
    action VARCHAR(255) NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    FOREIGN KEY (event_id) REFERENCES simple_events(id)
);

CREATE TABLE outbox_event (
    event_id BINARY(16) PRIMARY KEY,
    event_type VARCHAR(255) NOT NULL,
    version INT NOT NULL,
    occurred_at_utc DATETIME(6) NOT NULL,
    aggregate_id BINARY(16) NOT NULL,
    correlation_id BINARY(16) NOT NULL,
    payload VARCHAR(255) NOT NULL,
    sent_at DATETIME(6)
);
