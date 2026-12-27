CREATE TABLE ticket_booking (
    booking_id VARCHAR(36) PRIMARY KEY,
    confirmed_event VARCHAR(36) UNIQUE,
    cancelled_event VARCHAR(36) UNIQUE
);

CREATE TABLE ticket (
    id VARCHAR(36) PRIMARY KEY,
    booking_id VARCHAR(36) NOT NULL,
    booking_line_id VARCHAR(36),
    seat_no INT NOT NULL,
    customer_id BIGINT NOT NULL,
    event_id VARCHAR(36) NOT NULL,
    code_hash CHAR(64) UNIQUE NOT NULL,
    status VARCHAR(12) NOT NULL CHECK (status IN ('VALID','USED','CANCELLED')),
    issued_at TIMESTAMP(6) NOT NULL,
    used_at TIMESTAMP(6) NULL,
    FOREIGN KEY (booking_id) REFERENCES ticket_booking(booking_id),
    UNIQUE (booking_id, seat_no)
);
CREATE INDEX ticket_owner ON ticket(customer_id, issued_at);
CREATE INDEX ticket_line ON ticket(booking_line_id);

CREATE TABLE ticket_outbox (
    event_id VARCHAR(36) PRIMARY KEY,
    ticket_id VARCHAR(36) UNIQUE NOT NULL,
    envelope TEXT NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    sent_at TIMESTAMP(6) NULL,
    dead_lettered_at TIMESTAMP(6) NULL,
    FOREIGN KEY (ticket_id) REFERENCES ticket(id)
);
CREATE INDEX pending_events ON ticket_outbox(sent_at, dead_lettered_at, attempts, event_id);
