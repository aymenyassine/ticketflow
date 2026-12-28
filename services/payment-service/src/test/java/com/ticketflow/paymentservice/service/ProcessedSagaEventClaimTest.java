package com.ticketflow.paymentservice.service;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;

class ProcessedSagaEventClaimTest {
    private JdbcDataSource dataSource;
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;

    @BeforeEach void setup() {
        dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:claims-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;MODE=MySQL");
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE payment_processed_events (event_id BINARY(16) PRIMARY KEY, event_type VARCHAR(128) NOT NULL, processed_at TIMESTAMP NOT NULL)");
        tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }

    @Test void duplicateAndReloadHaveOnePersistentClaim() {
        UUID id = UUID.randomUUID();
        assertTrue(Boolean.TRUE.equals(tx.execute(status -> new ProcessedSagaEventClaim(jdbc).claim(id, "BookingCancelled"))));
        assertFalse(Boolean.TRUE.equals(tx.execute(status -> new ProcessedSagaEventClaim(new JdbcTemplate(dataSource)).claim(id, "BookingCancelled"))));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM payment_processed_events", Integer.class));
    }

    @Test void rollbackAllowsReplay() {
        UUID id = UUID.randomUUID();
        assertThrows(IllegalStateException.class, () -> tx.execute(status -> {
            assertTrue(new ProcessedSagaEventClaim(jdbc).claim(id, "BookingExpired"));
            throw new IllegalStateException("business rollback");
        }));
        assertTrue(Boolean.TRUE.equals(tx.execute(status -> new ProcessedSagaEventClaim(jdbc).claim(id, "BookingExpired"))));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM payment_processed_events", Integer.class));
    }

    @Test void concurrentClaimsYieldOneWinner() throws Exception {
        UUID id = UUID.randomUUID();
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> { start.await(); return tx.execute(status -> new ProcessedSagaEventClaim(jdbc).claim(id, "BookingCancelled")); });
            var b = pool.submit(() -> { start.await(); return tx.execute(status -> new ProcessedSagaEventClaim(jdbc).claim(id, "BookingCancelled")); });
            start.countDown();
            assertNotEquals(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS));
        }
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM payment_processed_events", Integer.class));
    }
}
