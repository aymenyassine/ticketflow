CREATE TABLE customers (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    keycloak_subject VARCHAR(255) UNIQUE,
    first_name VARCHAR(255) NOT NULL,
    last_name VARCHAR(255) NOT NULL,
    email VARCHAR(255) NOT NULL UNIQUE,
    phone VARCHAR(255),
    created_at DATETIME(6) NOT NULL
);
