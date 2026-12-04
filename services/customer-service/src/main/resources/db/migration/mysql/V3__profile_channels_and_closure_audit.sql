ALTER TABLE customers MODIFY COLUMN email VARCHAR(255) NULL;
ALTER TABLE customers ADD COLUMN display_name VARCHAR(255);
ALTER TABLE customers ADD COLUMN anonymized_at DATETIME(6);
CREATE INDEX ix_customers_retention ON customers (status, anonymized_at, closed_at);

CREATE TABLE customer_channel_preferences (
    customer_id BIGINT NOT NULL,
    channel VARCHAR(16) NOT NULL,
    enabled BOOLEAN NOT NULL,
    PRIMARY KEY (customer_id, channel),
    CONSTRAINT fk_preference_customer FOREIGN KEY (customer_id) REFERENCES customers(id)
);

CREATE TABLE channel_link (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    customer_id BIGINT NOT NULL,
    channel VARCHAR(16) NOT NULL,
    external_recipient VARCHAR(255) NOT NULL,
    UNIQUE (customer_id, channel),
    CONSTRAINT fk_link_customer FOREIGN KEY (customer_id) REFERENCES customers(id)
);

CREATE TABLE customer_audit (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    customer_id BIGINT NOT NULL,
    event_type VARCHAR(32) NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_audit_customer FOREIGN KEY (customer_id) REFERENCES customers(id)
);
