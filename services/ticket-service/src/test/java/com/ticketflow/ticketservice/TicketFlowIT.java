package com.ticketflow.ticketservice;

import com.sun.net.httpserver.HttpServer;
import com.ticketflow.kafka.constants.KafkaTopics;
import com.ticketflow.kafka.consumer.DomainEventReader;
import com.ticketflow.kafka.model.DomainEvent;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@Testcontainers
@org.springframework.test.annotation.DirtiesContext
@SpringBootTest(properties = {"spring.cloud.config.enabled=false", "ticketflow.ticket.listener=true", "spring.kafka.listener.auto-startup=true",
        "spring.kafka.admin.auto-create=true", "ticketflow.kafka.topics.create=true",
        "ticketflow.ticket.outbox-delay=PT0.3S", "ticketflow.ticket.client-secret=stub"})
@ActiveProfiles("test")
class TicketFlowIT {
    @Container static final MySQLContainer mysql = new MySQLContainer("mysql:8.4");
    @Container static final KafkaContainer kafka = new KafkaContainer("apache/kafka:4.1.1");
    static final UUID booking = UUID.randomUUID(), event = UUID.randomUUID();
    static final AtomicBoolean authenticated = new AtomicBoolean();
    static final UUID unavailable = UUID.randomUUID();
    static final AtomicInteger attempts = new AtomicInteger();
    static HttpServer server;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry props) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/token", request -> {
            var form = new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            boolean ok = form.contains("grant_type=client_credentials") && form.contains("client_id=ticket-service")
                    && form.contains("scope=booking%3Ainternal")
                    && form.contains("client_secret=stub");
            respond(request, ok, "{\"access_token\":\"machine\",\"expires_in\":300,\"scope\":\"booking:internal\"}");
        });
        server.createContext("/internal/v1/bookings/" + booking + "/confirmed", request -> {
            authenticated.set("Bearer machine".equals(request.getRequestHeaders().getFirst("Authorization"))
                    && "GET".equals(request.getRequestMethod()));
            respond(request, authenticated.get(), """
                    {"id":"%s","customerId":42,"eventId":"%s","quantity":2,"status":"CONFIRMED","eventTitle":"test"}
                    """.formatted(booking, event));
        });
        server.createContext("/internal/v1/bookings/" + unavailable + "/confirmed", request -> {
            attempts.incrementAndGet();
            try (request) { request.sendResponseHeaders(503, -1); }
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        props.add("ticketflow.ticket.token-uri", () -> base + "/token");
        props.add("spring.cloud.openfeign.client.config.booking-service.url", () -> base);
        props.add("spring.datasource.url", mysql::getJdbcUrl);
        props.add("spring.datasource.username", mysql::getUsername);
        props.add("spring.datasource.password", mysql::getPassword);
        props.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
    }

    static void respond(com.sun.net.httpserver.HttpExchange request, boolean ok, String body) throws IOException {
        try (request) {
            request.getResponseHeaders().set("Content-Type", "application/json");
            request.sendResponseHeaders(ok ? 200 : 403, 0);
            request.getResponseBody().write(body.getBytes(StandardCharsets.UTF_8));
        }
    }

    @AfterAll static void stop() { if (server != null) server.stop(0); }

    @Autowired KafkaTemplate<String, String> producer;
    @Autowired JsonMapper json;
    @Autowired DomainEventReader reader;
    @Autowired JdbcTemplate db;
    @Autowired TicketService tickets;

    @Test void confirmTwiceReadTwoEnvelopesThenCancel() throws Exception {
        var msg = DomainEvent.create("BookingConfirmed", booking, UUID.randomUUID(),
                Map.of("bookingId", booking, "customerId", 42, "eventId", event, "quantity", 2));
        for (int i = 0; i < 2; i++)
            producer.send(KafkaTopics.BOOKING, booking.toString(), json.writeValueAsString(msg)).get(10, TimeUnit.SECONDS);
        try (var consumer = new KafkaConsumer<String, String>(Map.of(
                "bootstrap.servers", kafka.getBootstrapServers(), "group.id", "ticket-test",
                "auto.offset.reset", "earliest"), new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(KafkaTopics.TICKET, "booking.events.v1.ticket.dlq"));
            producer.send(KafkaTopics.BOOKING, "invalid", "{}").get(10, TimeUnit.SECONDS);
            String retry = json.writeValueAsString(DomainEvent.create("BookingConfirmed", unavailable,
                    UUID.randomUUID(), Map.of("bookingId", unavailable, "customerId", 42, "eventId", event, "quantity", 2)));
            producer.send(KafkaTopics.BOOKING, unavailable.toString(), retry).get(10, TimeUnit.SECONDS);
            List<String> received = new ArrayList<>();
            List<String> dlq = new ArrayList<>();
            await().atMost(Duration.ofSeconds(50)).until(() -> {
                for (var record : consumer.poll(Duration.ofMillis(500))) {
                    if (record.topic().equals(KafkaTopics.TICKET)) received.add(record.value());
                    else dlq.add(record.value());
                }
                return received.size() >= 2 && dlq.size() >= 2;
            });
            assertThat(dlq).containsExactlyInAnyOrder("{}", retry);
            assertThat(attempts).hasValue(3);
            assertThat(received).hasSize(2);
            assertThat(authenticated).isTrue();
            var ids = tickets.mine(42).stream().map(TicketService.PersonalTicket::id).toList();
            assertThat(ids).hasSize(2);
            assertThat(received.stream().map(reader::read).map(e -> {
                assertThat(e.correlationId()).isEqualTo(msg.correlationId());
                return e.aggregateId();
            }).toList()).containsExactlyInAnyOrderElementsOf(ids);
            assertThat(db.queryForObject("SELECT count(*) FROM ticket_outbox", Integer.class)).isEqualTo(2);
            String code = tickets.mine(42).getFirst().code();
            Runnable scan = () -> {
                try {
                    tickets.verify(code, List.of(event.toString()));
                } catch (org.springframework.web.server.ResponseStatusException ex) {
                    assertThat(ex.getStatusCode().value()).isEqualTo(409);
                }
            };
            TicketTest.race(scan, scan);
            assertThat(tickets.usage(booking).usedCount()).isOne();
            producer.send(KafkaTopics.BOOKING, booking.toString(), json.writeValueAsString(
                    DomainEvent.create("BookingCancelled", booking, msg.correlationId(), msg.payload()))).get();
            await().atMost(Duration.ofSeconds(10)).until(() ->
                    tickets.mine(42).stream().anyMatch(t -> t.status() == TicketStatus.CANCELLED));
            assertThat(tickets.usage(booking).usedCount()).isOne();
        }
    }
}
