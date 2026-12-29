package com.ticketflow.customerservice.demo;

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

/** TF-011 demo loader backed by the shared contracts/fixtures/customers.json. */
@Component
@Profile("demo")
@Order(1)
public class DemoFixtureLoader implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DemoFixtureLoader.class);
    private static final String DEMO_MARKER = "demo-fixture";
    private static final String FIXTURE_PATH = "fixtures/customers.json";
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
            jdbc.update("DELETE FROM customer_channel_preferences WHERE customer_id IN "
                    + "(SELECT id FROM customers WHERE keycloak_subject LIKE ?)", DEMO_MARKER + "-%");
            jdbc.update("DELETE FROM customers WHERE keycloak_subject LIKE ?", DEMO_MARKER + "-%");
        }
        JsonNode fixtures = mapper.readTree(new ClassPathResource(FIXTURE_PATH).getInputStream());
        if (!fixtures.isArray()) throw new IllegalStateException("Fixture resource must be a JSON array: " + FIXTURE_PATH);
        for (JsonNode fixture : fixtures) insertIfAbsent(fixture);
        log.info("[DEMO] Customer fixtures loaded from {}", FIXTURE_PATH);
    }

    private void insertIfAbsent(JsonNode fixture) {
        long id = fixture.path("id").asLong();
        String marker = DEMO_MARKER + "-" + id;
        boolean exists = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT COUNT(*) > 0 FROM customers WHERE keycloak_subject = ?", Boolean.class, marker));
        if (exists) return;
        jdbc.update("""
                INSERT INTO customers
                  (id, keycloak_subject, first_name, last_name, email, phone, status,
                   created_at, closed_at, display_name, anonymized_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, marker, fixture.path("firstName").asText(), fixture.path("lastName").asText(),
                nullableText(fixture, "email"), nullableText(fixture, "phone"), fixture.path("status").asText("ACTIVE"),
                timestamp(fixture.path("createdAt").asText()), nullableTimestamp(fixture, "closedAt"),
                nullableText(fixture, "displayName"), nullableTimestamp(fixture, "anonymizedAt"));
    }

    private static String nullableText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static Timestamp timestamp(String value) { return Timestamp.from(Instant.parse(value)); }

    private static Timestamp nullableTimestamp(JsonNode node, String field) {
        String value = nullableText(node, field);
        return value == null ? null : timestamp(value);
    }
}
