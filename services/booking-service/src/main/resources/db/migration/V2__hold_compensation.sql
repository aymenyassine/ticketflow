CREATE TABLE inventory_hold_reference (
    id              BINARY(16)   NOT NULL PRIMARY KEY,
    version         BIGINT,
    -- No foreign key: the booking may never be saved.
    booking_id      BINARY(16)   NOT NULL,
    line_no         INT          NOT NULL,
    event_id        BINARY(16)   NOT NULL,
    tier_id         BINARY(16)   NOT NULL,
    quantity        INT          NOT NULL,
    hold_key        VARCHAR(100) NOT NULL,
    hold_id         BINARY(16),
    hold_expires_at DATETIME(6),
    state           VARCHAR(32)  NOT NULL,
    attempts        INT          NOT NULL,
    next_attempt_at DATETIME(6),
    last_error      VARCHAR(40),
    created_at      DATETIME(6)  NOT NULL,
    updated_at      DATETIME(6)  NOT NULL,
    unattached_since DATETIME(6),
    UNIQUE KEY uq_hold_reference_key (hold_key),
    UNIQUE KEY uq_hold_reference_line (booking_id, line_no),
    KEY ix_hold_reference_due (state, next_attempt_at),
    KEY ix_hold_reference_unattached (unattached_since)
);

-- ix_booking_status_expiry is left to Hibernate on databases older than expires_at.
ALTER TABLE simple_bookings
    ADD COLUMN confirmation_payment_id BINARY(16),
    MODIFY COLUMN status ENUM('CANCELLED','CONFIRMED','EXPIRED','PENDING') NOT NULL;
