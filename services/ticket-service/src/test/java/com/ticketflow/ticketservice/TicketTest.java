package com.ticketflow.ticketservice;

import com.ticketflow.kafka.constants.KafkaTopics;
import com.ticketflow.kafka.consumer.DomainEventReader;
import com.ticketflow.kafka.exceptions.InvalidEventException;
import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.kafka.producer.DomainEventPublisher;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.cloud.config.enabled=false")
@ActiveProfiles("test")
@AutoConfigureMockMvc
class TicketTest {
    @Autowired BookingConfirmedConsumer consumer;
    @Autowired TicketService service;
    @Autowired OutboxPublisher relay;
    @Autowired DomainEventReader reader;
    @Autowired JsonMapper json;
    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @MockitoBean BookingTicketFeignClient bookings;
    @MockitoBean CustomerFeignClient customers;
    @MockitoBean ServiceTokenProvider tokens;
    @MockitoBean DomainEventPublisher publisher;

    final UUID booking = UUID.randomUUID(), event = UUID.randomUUID(), correlation = UUID.randomUUID();
    final String me = "/api/v1/tickets/me", verifyPath = "/api/v1/tickets/verify";
    final String usage = "/internal/v1/bookings/" + booking + "/ticket-usage";
    final SimpleGrantedAuthority client = new SimpleGrantedAuthority("ROLE_CLIENT");
    final SimpleGrantedAuthority staff = new SimpleGrantedAuthority("ROLE_STAFF");

    String message(String type) {
        return json.writeValueAsString(DomainEvent.create(type, booking, correlation,
                Map.of("bookingId", booking, "customerId", 42, "eventId", event, "quantity", 3)));
    }

    @BeforeEach void setup() {
        db.update("DELETE FROM ticket_outbox");
        db.update("DELETE FROM ticket");
        db.update("DELETE FROM ticket_booking");
        when(tokens.authorizationHeader()).thenReturn("Bearer machine");
        when(bookings.confirmed(booking, "Bearer machine")).thenReturn(new ConfirmedBookingView(
                booking, 42, event, 3, "CONFIRMED", List.of(
                new ConfirmedBookingView.Line(UUID.randomUUID(), event, 2),
                new ConfirmedBookingView.Line(UUID.randomUUID(), event, 1))));
    }

    @Test void concurrentRedeliveryAndNewEnvelopeProduceThreeTickets() throws Exception {
        String raw = message("BookingConfirmed");
        race(() -> consumer.consume(raw), () -> consumer.consume(raw));
        consumer.consume(message("BookingConfirmed"));
        assertThat(service.mine(42)).hasSize(3).extracting(TicketService.PersonalTicket::code).doesNotHaveDuplicates();
        assertThat(db.queryForObject("SELECT count(DISTINCT booking_line_id) FROM ticket", Integer.class)).isEqualTo(2);
        var rows = db.queryForList("SELECT envelope FROM ticket_outbox", String.class);
        assertThat(rows).hasSize(3);
        for (String body : rows) {
            assertThat(body).doesNotContain("code", "hash");
            var issued = reader.read(body);
            assertThat(issued.correlationId()).isEqualTo(correlation);
            assertThat(issued.eventType()).isEqualTo("TicketIssued");
            assertThat(issued.payload().path("bookingId").asString()).isEqualTo(booking.toString());
        }
    }

    @Test void outboxRetriesAfterFailureAndStopsAfterAck() {
        consumer.consume(message("BookingConfirmed"));
        when(publisher.publish(eq(KafkaTopics.TICKET), any()))
                .thenReturn(CompletableFuture.failedFuture(new TimeoutException()))
                .thenReturn(CompletableFuture.completedFuture(null));
        relay.publishPending();
        assertThat(db.queryForObject("SELECT sum(attempts) FROM ticket_outbox", Integer.class)).isOne();
        relay.publishPending();
        relay.publishPending();
        verify(publisher, times(4)).publish(eq(KafkaTopics.TICKET), any());
        assertThat(db.queryForObject("SELECT count(sent_at) FROM ticket_outbox", Integer.class)).isEqualTo(3);
    }

    @Test void unavailableOrUnconfirmedDoesNotClaimBooking() {
        String raw = message("BookingConfirmed");
        when(bookings.confirmed(booking, "Bearer machine")).thenThrow(new IllegalStateException())
                .thenReturn(new ConfirmedBookingView(booking, 42, event, 3, "PENDING", null));
        assertThatThrownBy(() -> consumer.consume(raw)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> consumer.consume(raw)).isInstanceOf(InvalidEventException.class);
        assertThat(db.queryForObject("SELECT count(*) FROM ticket_booking", Integer.class)).isZero();
    }

    @Test void cancellationBeforeConfirmationIsDurable() {
        String cancel = message("BookingCancelled");
        consumer.consume(cancel);
        consumer.consume(cancel);
        consumer.consume(message("BookingConfirmed"));
        verifyNoInteractions(bookings);
        assertThat(service.mine(42)).isEmpty();
    }

    @Test void failedOutboxInsertRollsBackAllSeatsAndAllowsRetry() {
        String raw = message("BookingConfirmed");
        db.execute("ALTER TABLE ticket_outbox ADD CONSTRAINT fail_test CHECK (attempts > 0)");
        try {
            assertThatThrownBy(() -> consumer.consume(raw))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(service.mine(42)).isEmpty();
        } finally {
            db.execute("ALTER TABLE ticket_outbox DROP CONSTRAINT fail_test");
        }
        consumer.consume(raw);
        assertThat(service.mine(42)).hasSize(3);
    }

    @Test void racingCancellationLeavesNoValidTicket() throws Exception {
        race(() -> consumer.consume(message("BookingConfirmed")), () -> consumer.consume(message("BookingCancelled")));
        consumer.consume(message("BookingConfirmed"));
        assertThat(service.mine(42)).allMatch(t -> t.status() == TicketStatus.CANCELLED);
    }

    @Test void oneScanWinsAndCancellationPreservesUsage() throws Exception {
        consumer.consume(message("BookingConfirmed"));
        var mine = service.mine(42);
        var allowed = List.of(event.toString());
        var results = new ConcurrentLinkedQueue<Integer>();
        Runnable scan = () -> {
            try {
                service.verify(mine.getFirst().code(), allowed);
                results.add(200);
            } catch (ResponseStatusException ex) {
                results.add(ex.getStatusCode().value());
            }
        };
        race(scan, scan);
        assertThat(results).containsExactlyInAnyOrder(200, 409);
        consumer.consume(message("BookingCancelled"));
        assertThat(service.usage(booking)).isEqualTo(new TicketService.Usage(booking, true, 1));
        assertThatThrownBy(() -> service.verify(mine.get(1).code(), allowed))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("409");
        assertThat(service.mine(42)).allMatch(t -> t.code() == null);
    }

    @Test void ownerComesFromDelegatedTokenOnly() throws Exception {
        consumer.consume(message("BookingConfirmed"));
        when(customers.me("Bearer alice")).thenReturn(new CustomerFeignClient.Customer(42L));
        when(customers.me("Bearer bob")).thenReturn(new CustomerFeignClient.Customer(43L));
        mvc.perform(get(me)).andExpect(status().isUnauthorized());
        mvc.perform(get(me).with(jwt().authorities(staff))).andExpect(status().isForbidden());
        mvc.perform(get(me).with(jwt().jwt(j -> j.tokenValue("alice")).authorities(client)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].code").isString()).andExpect(jsonPath("$[0].codeHash").doesNotExist())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")));
        mvc.perform(get(me + "?customerId=42").with(jwt().jwt(j -> j.tokenValue("bob")).authorities(client)))
                .andExpect(content().json("[]"));
    }

    @Test void staffMustBeAssignedAndInternalCallerMustBeBooking() throws Exception {
        consumer.consume(message("BookingConfirmed"));
        var scan = json.writeValueAsString(Map.of("code", service.mine(42).getFirst().code()));
        var agent = jwt().jwt(j -> j.claim("ticket_events", List.of(event.toString()))).authorities(staff);
        mvc.perform(post(verifyPath).with(jwt().authorities(client)).contentType("application/json").content(scan))
                .andExpect(status().isForbidden());
        mvc.perform(post(verifyPath).with(jwt().jwt(j -> j.claim("ticket_events", List.of("other"))).authorities(staff))
                .contentType("application/json").content(scan)).andExpect(status().isForbidden());
        mvc.perform(post(verifyPath).with(agent).contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(verifyPath).with(agent).contentType("application/json").content("{\"code\":\"unknown\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(post(verifyPath).with(agent).contentType("application/json").content(scan))
                .andExpect(status().isOk()).andExpect(jsonPath("$.usedAt").exists());
        mvc.perform(post(verifyPath).with(agent).contentType("application/json").content(scan))
                .andExpect(status().isConflict());
        var scope = new SimpleGrantedAuthority("SCOPE_ticket:internal");
        mvc.perform(get(usage).with(jwt().authorities(client))).andExpect(status().isForbidden());
        mvc.perform(get(usage).with(jwt().authorities(scope))).andExpect(status().isForbidden());
        mvc.perform(get(usage).with(jwt().jwt(j -> j.claim("azp", "booking-service")).authorities(scope)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.anyUsed").value(true))
                .andExpect(jsonPath("$.usedCount").value(1));
    }

    static void race(Runnable left, Runnable right) throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            var start = new CyclicBarrier(2);
            var a = pool.submit(() -> { start.await(); left.run(); return null; });
            var b = pool.submit(() -> { start.await(); right.run(); return null; });
            a.get(15, TimeUnit.SECONDS);
            b.get(15, TimeUnit.SECONDS);
        }
    }
}
