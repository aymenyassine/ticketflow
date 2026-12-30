package com.ticketflow.assistantservice.ai;

import com.ticketflow.assistantservice.mcp.McpClient;
import com.ticketflow.assistantservice.mcp.McpHttpGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@ExtendWith(OutputCaptureExtension.class)
class TicketflowToolsTest {

    private static final String TOOLS_URL = "http://mcp/api/v1/mcp/tools/";
    private static final String TOKEN = "Bearer secret-token";
    private static final UUID EVENT = UUID.fromString("eb98ebff-c499-408a-a4f2-23d82a338931");
    private static final UUID BOOKING = UUID.fromString("0b6f3c1e-8a57-4c59-9d5e-0a5b7a0f0c11");

    private final Clock clock = Clock.fixed(Instant.parse("2027-01-10T10:00:00Z"), ZoneId.of("UTC"));
    private final ToolTrace trace = new ToolTrace();
    private MockRestServiceServer mcp;
    private TicketflowTools tools;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://mcp");
        mcp = MockRestServiceServer.bindTo(builder).build();
        tools = new TicketflowTools(new McpClient(new McpHttpGateway(builder),
                "search_public_events,get_public_event,get_my_bookings,get_booking_status",
                "get_my_bookings,get_booking_status"), clock);
    }

    @Test
    void searchStartsNowByDefaultAndNeverSendsTheTokenToThePublicCatalogue() {
        mcp.expect(requestTo(TOOLS_URL + "search_public_events"))
                .andExpect(headerDoesNotExist(HttpHeaders.AUTHORIZATION))
                .andExpect(jsonPath("$.from").value("2027-01-10T10:00:00Z"))
                .andExpect(jsonPath("$.to").doesNotExist())
                .andExpect(jsonPath("$.city").value("Tetouan"))
                .andExpect(jsonPath("$.size").value(10))
                .andRespond(json("{\"content\":[" + event(EVENT, "Concert") + "]}"));

        var events = tools.searchPublicEvents(null, "Tetouan", null, null, null, context(TOKEN));

        assertThat(events).singleElement().satisfies(event -> {
            assertThat(event.id()).isEqualTo(EVENT);
            assertThat(event.startsAt()).isEqualTo(LocalDateTime.parse("2027-02-01T20:00:00"));
        });
        assertThat(trace.lastTool()).isEqualTo("search_public_events");
        assertThat(trace.upcomingEvents()).containsEntry(EVENT, "Concert");
        mcp.verify();
    }

    @Test
    void searchTurnsDaysIntoAnInclusivePeriodAndIgnoresThePast() {
        mcp.expect(jsonPath("$.from").value("2027-01-15T00:00:00Z"))
                .andExpect(jsonPath("$.to").value("2027-01-16T23:59:59Z"))
                .andRespond(json("{\"content\":[]}"));
        mcp.expect(jsonPath("$.from").value("2027-01-10T10:00:00Z")).andRespond(json("{\"content\":[]}"));

        tools.searchPublicEvents(null, null, LocalDate.of(2027, 1, 15), LocalDate.of(2027, 1, 16), null, context(null));
        tools.searchPublicEvents(null, null, LocalDate.of(2020, 1, 1), null, null, context(null));
        mcp.verify();

        assertThatThrownBy(() -> tools.searchPublicEvents(
                null, null, null, LocalDate.of(2027, 1, 9), null, context(null)))
                .isInstanceOf(TicketflowException.class);
    }

    @Test
    void searchReturnsAtMostTenEvents() {
        String content = IntStream.range(0, 15).mapToObj(i -> event(UUID.randomUUID(), "Concert " + i))
                .collect(Collectors.joining(","));
        mcp.expect(requestTo(TOOLS_URL + "search_public_events")).andRespond(json("{\"content\":[" + content + "]}"));

        assertThat(tools.searchPublicEvents(null, null, null, null, null, context(null))).hasSize(10);
    }

    @Test
    void descriptionIsShortenedToTwoHundredCharactersOnOneLine() {
        mcp.expect(requestTo(TOOLS_URL + "get_public_event"))
                .andExpect(jsonPath("$.eventId").value(EVENT.toString()))
                .andRespond(json("""
                        {"id":"%s","title":"Concert","description":"Ligne 1\\n\\nLigne 2 %s",
                         "startsAt":"2027-02-01T20:00:00Z","price":100,
                         "tiers":[{"name":"vip","price":200,"availability":"LIMITED"}]}
                        """.formatted(EVENT, "x".repeat(400))));

        var event = tools.getPublicEvent(EVENT, context(null));

        assertThat(event.description()).hasSize(200).startsWith("Ligne 1 Ligne 2 x").endsWith("…")
                .doesNotContain("\n");
        assertThat(event.tiers()).singleElement()
                .satisfies(tier -> assertThat(tier.availability()).isEqualTo("LIMITED"));
    }

    @Test
    void personalToolsRefuseToRunWithoutToken() {
        assertThatThrownBy(() -> tools.getMyBookings(null, context(null))).isInstanceOf(TicketflowException.class);
        assertThatThrownBy(() -> tools.getBookingStatus(BOOKING, context(null)))
                .isInstanceOf(TicketflowException.class);

        assertThat(trace.isIdentityRequired()).isTrue();
        assertThat(trace.lastTool()).isNull();
        mcp.verify(); // aucun appel HTTP
    }

    @Test
    void personalToolsForwardTheTokenWithoutLoggingIt(CapturedOutput output) {
        mcp.expect(requestTo(TOOLS_URL + "get_my_bookings"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, TOKEN))
                .andRespond(json("""
                        [{"id":"%s","eventId":"%s","eventTitle":"Concert","quantity":2,"totalPrice":200,
                          "status":"CONFIRMED"}]""".formatted(BOOKING, EVENT)));

        var bookings = tools.getMyBookings(null, context(TOKEN));

        assertThat(bookings).singleElement().satisfies(booking -> {
            assertThat(booking.id()).isEqualTo(BOOKING);
            assertThat(booking.eventId()).isEqualTo(EVENT);
        });
        assertThat(output).contains("tool=get_my_bookings sub=alice").doesNotContain("secret-token");
    }

    @Test
    void failureNeverExposesTheResponseBody(CapturedOutput output) {
        mcp.expect(requestTo(TOOLS_URL + "get_my_bookings"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR).body("SQL password=hunter2"));

        assertThatThrownBy(() -> tools.getMyBookings(null, context(TOKEN)))
                .isInstanceOf(TicketflowException.class)
                .hasNoCause()
                .hasMessageNotContainingAny("hunter2", "500");
        assertThat(output).doesNotContain("hunter2").doesNotContain("secret-token");
        assertThat(trace.hasFailed()).isTrue();
    }

    private ToolContext context(String authorization) {
        return new ToolContext(TicketflowTools.context("alice", authorization, UUID.randomUUID(), trace));
    }

    private static org.springframework.test.web.client.ResponseCreator json(String data) {
        return withSuccess("{\"tool\":\"t\",\"data\":" + data + "}", MediaType.APPLICATION_JSON);
    }

    private static String event(UUID id, String title) {
        return """
                {"id":"%s","title":"%s","city":"Tetouan","startsAt":"2027-02-01T20:00:00Z",
                 "startingPrice":100,"availability":"AVAILABLE"}""".formatted(id, title);
    }
}
