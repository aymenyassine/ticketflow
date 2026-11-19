CREATE TABLE simple_events (
    id BINARY(16) PRIMARY KEY,
    title VARCHAR(255) NOT NULL,
    description VARCHAR(2000) NOT NULL,
    venue VARCHAR(255) NOT NULL,
    starts_at DATETIME(6) NOT NULL,
    price DECIMAL(19,2) NOT NULL,
    capacity INT NOT NULL,
    status ENUM('CLOSED','DRAFT','PUBLISHED') NOT NULL,
    created_at DATETIME(6) NOT NULL,
    organizer_subject VARCHAR(255)
);
