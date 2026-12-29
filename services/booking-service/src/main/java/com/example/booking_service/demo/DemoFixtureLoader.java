package com.example.booking_service.demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.boot.SpringApplication;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import java.io.UncheckedIOException;

import java.io.IOException;
import java.sql.Timestamp;
import java.time.Instant;

/** TF-011 demo loader backed by the shared contracts/fixtures/bookings.json. */
@Component
@Profile("demo")
@Order(1)
public class DemoFixtureLoader implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DemoFixtureLoader.class);
    private static final String FIXTURE_PATH = "fixtures/bookings.json";
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ConfigurableApplicationContext context;
    private final boolean oneShot;
    private final TransactionTemplate transaction;

    public DemoFixtureLoader(JdbcTemplate jdbc, ObjectMapper mapper, ConfigurableApplicationContext context,
            @Value("${demo.one-shot:false}") boolean oneShot,
            org.springframework.transaction.PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.context = context;
        this.oneShot = oneShot;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        try {
            transaction.executeWithoutResult(status -> {
                try { load(args); } catch (IOException e) { throw new UncheckedIOException(e); }
            });
        } catch (UncheckedIOException e) { throw e.getCause(); }
        if (oneShot) SpringApplication.exit(context, () -> 0);
    }

    void load(ApplicationArguments args) throws IOException {
        if (args.containsOption("demo.reset")) {
            jdbc.update("DELETE FROM simple_bookings WHERE idempotency_key LIKE 'fixture-booking-%'");
        }
        JsonNode fixtures = mapper.readTree(new ClassPathResource(FIXTURE_PATH).getInputStream());
        if (!fixtures.isArray()) throw new IllegalStateException("Fixture resource must be a JSON array: " + FIXTURE_PATH);
        for (JsonNode fixture : fixtures) insertIfAbsent(fixture);
        log.info("[DEMO] Booking fixtures loaded from {}", FIXTURE_PATH);
    }

    private void insertIfAbsent(JsonNode fixture) {
        String id = fixture.path("id").asText();
        String idemKey = fixture.path("idempotencyKey").asText();
        boolean exists = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT COUNT(*) > 0 FROM simple_bookings WHERE idempotency_key = ?", Boolean.class, idemKey));
        if (exists) return;
        JsonNode expiresAt = fixture.get("expiresAt");
        jdbc.update("""
                INSERT INTO simple_bookings
                  (id, customer_id, event_id, event_title, quantity, unit_price,
                   total_price, status, created_at, idempotency_key, expires_at, version)
                VALUES (UUID_TO_BIN(?), ?, UUID_TO_BIN(?), ?, ?, ?, ?, ?, ?, ?, ?, 0)
                """, id, fixture.path("customerId").asLong(), fixture.path("eventId").asText(),
                fixture.path("eventTitle").asText(), fixture.path("quantity").asInt(),
                fixture.path("unitPrice").asDouble(), fixture.path("totalPrice").asDouble(),
                fixture.path("status").asText(), timestamp(fixture.path("createdAt").asText()), idemKey,
                expiresAt == null || expiresAt.isNull() ? null : timestamp(expiresAt.asText()));
    }

    private static Timestamp timestamp(String value) { return Timestamp.from(Instant.parse(value)); }
}
