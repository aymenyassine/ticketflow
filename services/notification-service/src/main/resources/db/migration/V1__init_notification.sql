CREATE TABLE notification_requests (
    id             BINARY(16)   PRIMARY KEY,
    event_id       BINARY(16)   NOT NULL,
    event_type     VARCHAR(64)  NOT NULL,
    customer_id    BIGINT       NOT NULL,
    channel        VARCHAR(24)  NOT NULL,
    purpose        VARCHAR(24)  NOT NULL,
    status         VARCHAR(32)  NOT NULL,
    correlation_id BINARY(16)   NOT NULL,
    subject        VARCHAR(255) NOT NULL,
    body           TEXT         NOT NULL,
    created_at     TIMESTAMP(6) NOT NULL,
    updated_at     TIMESTAMP(6) NOT NULL,
    sent_at        TIMESTAMP(6),
    CONSTRAINT uk_notification_event_channel UNIQUE (event_id, channel)
);

CREATE INDEX idx_notification_requests_customer ON notification_requests (customer_id, created_at);

CREATE TABLE delivery_attempts (
    id                      BINARY(16)   PRIMARY KEY,
    notification_request_id BINARY(16)   NOT NULL,
    attempt_no              INT          NOT NULL,
    result                  VARCHAR(24)  NOT NULL,
    error_code              VARCHAR(64),
    attempted_at            TIMESTAMP(6) NOT NULL,
    CONSTRAINT fk_delivery_attempt_request FOREIGN KEY (notification_request_id) REFERENCES notification_requests (id)
);

CREATE INDEX idx_delivery_attempts_request ON delivery_attempts (notification_request_id, attempt_no);
