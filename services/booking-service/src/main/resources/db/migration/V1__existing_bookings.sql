-- Schema previously created by Hibernate. An existing database is baselined at V1 and skips this file.
CREATE TABLE simple_bookings (
    id              BINARY(16)    NOT NULL PRIMARY KEY,
    created_at      DATETIME(6)   NOT NULL,
    customer_id     BIGINT        NOT NULL,
    event_id        BINARY(16)    NOT NULL,
    event_title     VARCHAR(255)  NOT NULL,
    expires_at      DATETIME(6),
    idempotency_key VARCHAR(255),
    quantity        INT           NOT NULL,
    status          ENUM('CANCELLED','CONFIRMED','EXPIRED','PENDING') NOT NULL,
    total_price     DECIMAL(19,2) NOT NULL,
    unit_price      DECIMAL(19,2) NOT NULL,
    version         BIGINT,
    UNIQUE KEY UK7qxjq02n8evj1l1gotb6l15b8 (idempotency_key, customer_id),
    KEY ix_booking_status_expiry (status, expires_at)
);

CREATE TABLE booking_line (
    id                BINARY(16)    NOT NULL PRIMARY KEY,
    event_id          BINARY(16)    NOT NULL,
    event_title       VARCHAR(255)  NOT NULL,
    inventory_hold_id BINARY(16),
    quantity          INT           NOT NULL,
    tier_id           BINARY(16)    NOT NULL,
    tier_label        VARCHAR(255)  NOT NULL,
    unit_price        DECIMAL(19,2) NOT NULL,
    booking_id        BINARY(16)    NOT NULL,
    CONSTRAINT FKb6rf0vfcghpq5tmqpxogktfbj FOREIGN KEY (booking_id) REFERENCES simple_bookings (id)
);

CREATE TABLE seat_inventory (
    event_id BINARY(16) NOT NULL PRIMARY KEY,
    capacity INT        NOT NULL,
    reserved INT        NOT NULL,
    version  BIGINT
);
