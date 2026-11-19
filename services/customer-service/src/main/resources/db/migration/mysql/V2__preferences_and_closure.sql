ALTER TABLE customers ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE';
ALTER TABLE customers ADD COLUMN closed_at DATETIME(6);
ALTER TABLE customers ADD COLUMN preferred_locale VARCHAR(10) NOT NULL DEFAULT 'fr';
ALTER TABLE customers ADD COLUMN transactional_emails BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE customers ADD COLUMN informational_emails BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE customers ADD CONSTRAINT ck_customer_lifecycle CHECK (
    (status = 'ACTIVE' AND closed_at IS NULL) OR (status = 'CLOSED' AND closed_at IS NOT NULL)
);
