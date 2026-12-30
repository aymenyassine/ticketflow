package com.ticketflow.assistantservice.ai;

import com.ticketflow.assistantservice.mcp.McpClient;
import com.ticketflow.assistantservice.mcp.McpTool;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Outils en lecture seule proposés au modèle.
 *
 * <p>Ils passent par {@link McpClient}, qui garde l'allowlist et l'audit existants. Le jeton et
 * l'identité arrivent par {@link ToolContext}, que Spring AI n'envoie jamais au modèle.
 */
@Component
public class TicketflowTools {

    static final int MAX_RESULTS = 10;
    static final int MAX_TEXT = 200;

    private static final String SUBJECT = "sub";
    private static final String AUTHORIZATION = "authorization";
    private static final String CORRELATION_ID = "correlationId";
    private static final String TRACE = "trace";

    private static final Logger log = LoggerFactory.getLogger(TicketflowTools.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final McpClient mcpClient;
    private final Clock clock;

    public TicketflowTools(McpClient mcpClient, Clock clock) {
        this.mcpClient = mcpClient;
        this.clock = clock;
    }

    /** Contexte d'un appel. {@code authorization} est null pour un chat Telegram non lié. */
    public static Map<String, Object> context(
            String subject, String authorization, UUID correlationId, ToolTrace trace) {
        Map<String, Object> context = new HashMap<>();
        context.put(SUBJECT, subject);
        context.put(CORRELATION_ID, correlationId);
        context.put(TRACE, trace);
        if (authorization != null) {
            context.put(AUTHORIZATION, authorization);
        }
        return context;
    }

    @Tool(name = "search_public_events", description = """
            Recherche les événements publiés et à venir : identifiant, titre, ville, date, prix de départ en MAD \
            et disponibilité. Renvoie au plus 10 résultats, du plus proche au plus lointain.""")
    public List<EventView> searchPublicEvents(
            @ToolParam(required = false, description = """
                    Nom d'artiste ou titre précis. Ne jamais y mettre un mot générique comme concert, festival, \
                    spectacle ou événement.""") String query,
            @ToolParam(required = false, description = "Ville sans accent, par exemple Tetouan") String city,
            @ToolParam(required = false, description = "Premier jour, format AAAA-MM-JJ") LocalDate from,
            @ToolParam(required = false, description = "Dernier jour inclus, format AAAA-MM-JJ") LocalDate to,
            @ToolParam(required = false, description = "Prix maximal en MAD") BigDecimal maxPrice,
            ToolContext context) {

        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant start = from == null ? now : from.atStartOfDay(clock.getZone()).toInstant();
        if (start.isBefore(now)) {
            start = now;
        }
        Map<String, Object> arguments = new HashMap<>();
        arguments.put("from", start.toString());
        arguments.put("size", MAX_RESULTS);
        if (to != null) {
            Instant end = to.plusDays(1).atStartOfDay(clock.getZone()).toInstant().minusSeconds(1);
            if (end.isBefore(start)) {
                throw new TicketflowException("Cette période est passée ou ses dates sont inversées");
            }
            arguments.put("to", end.toString());
        }
        if (query != null && !query.isBlank()) {
            arguments.put("q", shorten(query));
        }
        if (city != null && !city.isBlank()) {
            arguments.put("city", shorten(city));
        }
        if (maxPrice != null) {
            arguments.put("maxPrice", maxPrice);
        }

        EventPage page = call("search_public_events", arguments, false, context, new TypeReference<>() {});
        List<EventSummary> events = page.content() == null ? List.of() : page.content();
        return events.stream().limit(MAX_RESULTS).map(event -> {
            EventView view = new EventView(event.id(), shorten(event.title()), null, shorten(event.city()), null,
                    local(event.startsAt()), event.startingPrice(), event.availability(), null);
            remember(view, event.startsAt(), context);
            return view;
        }).toList();
    }

    @Tool(name = "get_public_event", description = """
            Donne le détail d'un événement publié : description, lieu, prix et disponibilité de chaque catégorie \
            de billets.""")
    public EventView getPublicEvent(
            @ToolParam(description = "Identifiant UUID renvoyé par search_public_events") UUID eventId,
            ToolContext context) {

        EventDetail event = call("get_public_event", Map.of("eventId", eventId.toString()), false, context,
                new TypeReference<>() {});
        List<TierView> tiers = event.tiers() == null ? List.of() : event.tiers().stream()
                .limit(MAX_RESULTS)
                .map(tier -> new TierView(shorten(tier.name()), tier.price(), tier.availability()))
                .toList();
        EventView view = new EventView(event.id(), shorten(event.title()), shorten(event.description()),
                shorten(event.city()), shorten(event.venue()), local(event.startsAt()), event.price(), null, tiers);
        remember(view, event.startsAt(), context);
        return view;
    }

    @Tool(name = "get_my_bookings", description =
            "Liste au plus 10 réservations de l'utilisateur connecté, avec leur statut et leur montant en MAD.")
    public List<BookingView> getMyBookings(
            @ToolParam(required = false, description = "PENDING, CONFIRMED, CANCELLED ou EXPIRED") String status,
            ToolContext context) {

        Map<String, Object> arguments = new HashMap<>();
        arguments.put("limit", MAX_RESULTS);
        if (status != null && !status.isBlank()) {
            arguments.put("status", status);
        }
        List<Booking> bookings = call("get_my_bookings", arguments, true, context, new TypeReference<>() {});
        return bookings.stream().limit(MAX_RESULTS).map(this::view).toList();
    }

    @Tool(name = "get_booking_status", description = "Donne le statut d'une réservation de l'utilisateur connecté.")
    public BookingView getBookingStatus(
            @ToolParam(description = "Identifiant UUID de la réservation") UUID bookingId, ToolContext context) {
        return view(call("get_booking_status", Map.of("bookingId", bookingId.toString()), true, context,
                new TypeReference<Booking>() {}));
    }

    private <T> T call(String tool, Map<String, Object> arguments, boolean personal, ToolContext context,
            TypeReference<T> type) {
        String subject = (String) context.getContext().get(SUBJECT);
        String authorization = (String) context.getContext().get(AUTHORIZATION);
        ToolTrace trace = trace(context);

        if (personal && (authorization == null || authorization.isBlank())) {
            trace.identityRequired();
            throw new TicketflowException("L'utilisateur doit d'abord lier son compte TicketFlow");
        }
        log.info("tool={} sub={}", tool, subject);

        McpTool.ToolResult result = mcpClient.invoke(
                new McpTool.ToolCall(tool, arguments, authorization),
                subject, (UUID) context.getContext().get(CORRELATION_ID));
        Object data = result.data() instanceof Map<?, ?> envelope ? envelope.get("data") : null;
        if (!result.success() || data == null) {
            trace.failed();
            throw new TicketflowException("Donnée introuvable ou service momentanément indisponible");
        }
        try {
            T converted = JSON.convertValue(data, type);
            trace.succeeded(tool);
            return converted;
        } catch (JacksonException ex) {
            trace.failed();
            log.warn("tool={} sub={} unreadable response", tool, subject);
            throw new TicketflowException("Donnée illisible");
        }
    }

    private void remember(EventView view, Instant startsAt, ToolContext context) {
        if (view.id() != null && startsAt != null && !startsAt.isBefore(clock.instant())) {
            trace(context).upcomingEvent(view.id(), view.title());
        }
    }

    private static ToolTrace trace(ToolContext context) {
        return (ToolTrace) context.getContext().get(TRACE);
    }

    private BookingView view(Booking booking) {
        return new BookingView(booking.id(), booking.eventId(), shorten(booking.eventTitle()), booking.quantity(),
                booking.totalPrice(), booking.status(), local(booking.expiresAt()));
    }

    private LocalDateTime local(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, clock.getZone());
    }

    /** Une seule ligne de 200 caractères au plus. */
    static String shorten(String text) {
        if (text == null) {
            return null;
        }
        String line = text.replaceAll("[\\s\\p{Cntrl}]+", " ").trim();
        return line.length() <= MAX_TEXT ? line : line.substring(0, MAX_TEXT - 1) + "…";
    }

    /** Vues transmises au modèle. */
    public record EventView(UUID id, String title, String description, String city, String venue,
            LocalDateTime startsAt, BigDecimal price, String availability, List<TierView> tiers) {}

    public record TierView(String name, BigDecimal price, String availability) {}

    public record BookingView(UUID id, UUID eventId, String eventTitle, int quantity, BigDecimal totalPrice,
            String status, LocalDateTime expiresAt) {}

    /** Réponses du serveur MCP. */
    private record EventPage(List<EventSummary> content) {}

    private record EventSummary(UUID id, String title, String city, Instant startsAt, BigDecimal startingPrice,
            String availability) {}

    private record EventDetail(UUID id, String title, String description, String venue, String city,
            Instant startsAt, BigDecimal price, List<TierView> tiers) {}

    private record Booking(UUID id, UUID eventId, String eventTitle, int quantity, BigDecimal totalPrice,
            String status, Instant expiresAt) {}
}
