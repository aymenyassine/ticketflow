package com.ticketflow.mcpserver.tool;

import com.ticketflow.mcpserver.exception.McpToolValidationException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Strict allowlist and JSON Schema registry for TicketFlow MCP tools.
 * Only the 4 read-only tools defined here may be listed or invoked.
 */
@Component
public class ToolSchemaRegistry {

    public static final String SEARCH_PUBLIC_EVENTS = "search_public_events";
    public static final String GET_PUBLIC_EVENT = "get_public_event";
    public static final String GET_MY_BOOKINGS = "get_my_bookings";
    public static final String GET_BOOKING_STATUS = "get_booking_status";

    public static final int MAX_PAGE = 1000;
    public static final int MAX_SIZE = 50;
    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_TEXT_LENGTH = 200;
    public static final int MAX_CITY_LENGTH = 100;

    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\p{Cntrl}]");
    private static final Pattern SORT_PATTERN = Pattern.compile("^(startAt|price|title)(,(asc|desc))?$");
    private static final Set<String> BOOKING_STATUSES = Set.of("PENDING", "CONFIRMED", "CANCELLED", "EXPIRED");

    private final Map<String, ToolDescriptor> tools;

    public ToolSchemaRegistry() {
        Map<String, ToolDescriptor> map = new LinkedHashMap<>();
        map.put(SEARCH_PUBLIC_EVENTS, new ToolDescriptor(
                SEARCH_PUBLIC_EVENTS,
                "Search published public events with optional filters and pagination.",
                false,
                List.of(),
                searchPublicEventsSchema()));
        map.put(GET_PUBLIC_EVENT, new ToolDescriptor(
                GET_PUBLIC_EVENT,
                "Retrieve public details and ticket tier availability for a published event.",
                false,
                List.of(),
                getPublicEventSchema()));
        map.put(GET_MY_BOOKINGS, new ToolDescriptor(
                GET_MY_BOOKINGS,
                "List bookings belonging to the authenticated delegated customer.",
                true,
                List.of("ROLE_CLIENT", "SCOPE_customer:self|SCOPE_mcp:read"),
                getMyBookingsSchema()));
        map.put(GET_BOOKING_STATUS, new ToolDescriptor(
                GET_BOOKING_STATUS,
                "Retrieve the current status of a specific booking owned by the delegated customer.",
                true,
                List.of("ROLE_CLIENT", "SCOPE_customer:self|SCOPE_mcp:read"),
                getBookingStatusSchema()));
        this.tools = Map.copyOf(map);
    }

    public List<ToolDescriptor> listTools() {
        return List.copyOf(tools.values());
    }

    public ToolDescriptor requireAllowedTool(String toolName) {
        if (toolName == null || toolName.isBlank()) {
            throw new McpToolValidationException("UNKNOWN_TOOL", "Tool name must not be blank");
        }
        String normalized = toolName.trim();
        ToolDescriptor descriptor = tools.get(normalized);
        if (descriptor == null) {
            throw new McpToolValidationException("UNKNOWN_TOOL", "Unknown or disallowed MCP tool: " + sanitizeName(normalized));
        }
        return descriptor;
    }

    public Map<String, Object> validateArguments(ToolDescriptor tool, Map<String, Object> rawArguments) {
        Map<String, Object> args = rawArguments == null ? Map.of() : rawArguments;
        if (args.size() > 16) {
            throw new McpToolValidationException("Too many arguments supplied");
        }
        Set<String> allowedKeys = allowedKeysFor(tool.name());
        for (String key : args.keySet()) {
            if (key == null || !allowedKeys.contains(key)) {
                throw new McpToolValidationException("Unknown or disallowed argument: " + sanitizeName(key));
            }
        }
        return switch (tool.name()) {
            case SEARCH_PUBLIC_EVENTS -> validateSearchPublicEvents(args);
            case GET_PUBLIC_EVENT -> validateGetPublicEvent(args);
            case GET_MY_BOOKINGS -> validateGetMyBookings(args);
            case GET_BOOKING_STATUS -> validateGetBookingStatus(args);
            default -> throw new McpToolValidationException("UNKNOWN_TOOL", "Unsupported tool");
        };
    }

    private Set<String> allowedKeysFor(String toolName) {
        return switch (toolName) {
            case SEARCH_PUBLIC_EVENTS -> Set.of("q", "city", "category", "from", "to", "minPrice", "maxPrice", "page", "size", "sort");
            case GET_PUBLIC_EVENT -> Set.of("eventId");
            case GET_MY_BOOKINGS -> Set.of("status", "limit");
            case GET_BOOKING_STATUS -> Set.of("bookingId");
            default -> Set.of();
        };
    }

    private Map<String, Object> validateSearchPublicEvents(Map<String, Object> args) {
        Map<String, Object> clean = new LinkedHashMap<>();
        String q = optionalText(args.get("q"), "q", MAX_TEXT_LENGTH);
        if (q != null) clean.put("q", q);

        String city = optionalText(args.get("city"), "city", MAX_CITY_LENGTH);
        if (city != null) clean.put("city", city);

        UUID category = optionalUuid(args.get("category"), "category");
        if (category != null) clean.put("category", category.toString());

        Instant from = optionalInstant(args.get("from"), "from");
        Instant to = optionalInstant(args.get("to"), "to");
        if (from != null && to != null && from.isAfter(to)) {
            throw new McpToolValidationException("Argument 'from' must not be after 'to'");
        }
        if (from != null) clean.put("from", from.toString());
        if (to != null) clean.put("to", to.toString());

        BigDecimal minPrice = optionalNonNegativeDecimal(args.get("minPrice"), "minPrice");
        BigDecimal maxPrice = optionalNonNegativeDecimal(args.get("maxPrice"), "maxPrice");
        if (minPrice != null && maxPrice != null && minPrice.compareTo(maxPrice) > 0) {
            throw new McpToolValidationException("Argument 'minPrice' must not exceed 'maxPrice'");
        }
        if (minPrice != null) clean.put("minPrice", minPrice.toPlainString());
        if (maxPrice != null) clean.put("maxPrice", maxPrice.toPlainString());

        Integer page = optionalBoundedInt(args.get("page"), "page", 0, MAX_PAGE);
        clean.put("page", page != null ? page : 0);

        Integer size = optionalBoundedInt(args.get("size"), "size", 1, MAX_SIZE);
        clean.put("size", size != null ? size : DEFAULT_SIZE);

        String sort = optionalText(args.get("sort"), "sort", 32);
        if (sort != null) {
            if (!SORT_PATTERN.matcher(sort).matches()) {
                throw new McpToolValidationException("Unsupported sort format");
            }
            clean.put("sort", sort);
        }
        return Map.copyOf(clean);
    }

    private Map<String, Object> validateGetPublicEvent(Map<String, Object> args) {
        UUID eventId = requiredUuid(args.get("eventId"), "eventId");
        return Map.of("eventId", eventId);
    }

    private Map<String, Object> validateGetMyBookings(Map<String, Object> args) {
        Map<String, Object> clean = new LinkedHashMap<>();
        String status = optionalText(args.get("status"), "status", 20);
        if (status != null) {
            String upper = status.toUpperCase();
            if (!BOOKING_STATUSES.contains(upper)) {
                throw new McpToolValidationException("Invalid booking status filter");
            }
            clean.put("status", upper);
        }
        Integer limit = optionalBoundedInt(args.get("limit"), "limit", 1, MAX_SIZE);
        clean.put("limit", limit != null ? limit : DEFAULT_SIZE);
        return Map.copyOf(clean);
    }

    private Map<String, Object> validateGetBookingStatus(Map<String, Object> args) {
        UUID bookingId = requiredUuid(args.get("bookingId"), "bookingId");
        return Map.of("bookingId", bookingId);
    }

    private static String optionalText(Object raw, String name, int maxLen) {
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof String str)) {
            throw new McpToolValidationException("Argument '" + name + "' must be a string");
        }
        if (CONTROL_CHARS.matcher(str).find()) {
            throw new McpToolValidationException("Argument '" + name + "' contains disallowed control characters");
        }
        String trimmed = str.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > maxLen) {
            throw new McpToolValidationException("Argument '" + name + "' exceeds max length of " + maxLen);
        }
        return trimmed;
    }

    private static UUID requiredUuid(Object raw, String name) {
        if (raw == null) {
            throw new McpToolValidationException("Missing required argument '" + name + "'");
        }
        return parseUuid(raw, name);
    }

    private static UUID optionalUuid(Object raw, String name) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof String str && str.isBlank()) {
            return null;
        }
        return parseUuid(raw, name);
    }

    private static UUID parseUuid(Object raw, String name) {
        if (!(raw instanceof String str) || CONTROL_CHARS.matcher(str).find()) {
            throw new McpToolValidationException("Argument '" + name + "' must be a valid UUID string");
        }
        String trimmed = str.trim();
        if (trimmed.length() > 36) {
            throw new McpToolValidationException("Argument '" + name + "' must be a valid UUID string");
        }
        try {
            return UUID.fromString(trimmed);
        } catch (IllegalArgumentException ex) {
            throw new McpToolValidationException("Argument '" + name + "' must be a valid UUID");
        }
    }

    private static Instant optionalInstant(Object raw, String name) {
        String text = optionalText(raw, name, 40);
        if (text == null) {
            return null;
        }
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException ex) {
            throw new McpToolValidationException("Argument '" + name + "' must be an ISO-8601 instant");
        }
    }

    private static BigDecimal optionalNonNegativeDecimal(Object raw, String name) {
        if (raw == null) {
            return null;
        }
        BigDecimal value;
        if (raw instanceof Number num) {
            if (num instanceof Double d && (!Double.isFinite(d))) {
                throw new McpToolValidationException("Argument '" + name + "' must be a finite number");
            }
            if (num instanceof Float f && (!Float.isFinite(f))) {
                throw new McpToolValidationException("Argument '" + name + "' must be a finite number");
            }
            value = new BigDecimal(num.toString());
        } else if (raw instanceof String str && !str.isBlank()) {
            if (str.length() > 24 || CONTROL_CHARS.matcher(str).find()) {
                throw new McpToolValidationException("Argument '" + name + "' must be a valid decimal");
            }
            try {
                value = new BigDecimal(str.trim());
            } catch (NumberFormatException ex) {
                throw new McpToolValidationException("Argument '" + name + "' must be a valid decimal");
            }
        } else {
            throw new McpToolValidationException("Argument '" + name + "' must be a number");
        }
        if (value.signum() < 0) {
            throw new McpToolValidationException("Argument '" + name + "' must not be negative");
        }
        return value;
    }

    private static Integer optionalBoundedInt(Object raw, String name, int min, int max) {
        if (raw == null) {
            return null;
        }
        int value;
        if (raw instanceof Integer i) {
            value = i;
        } else if (raw instanceof Long l) {
            if (l < min || l > max) {
                throw new McpToolValidationException("Argument '" + name + "' must be between " + min + " and " + max);
            }
            value = l.intValue();
        } else if (raw instanceof Number n) {
            double d = n.doubleValue();
            if (!Double.isFinite(d) || d != Math.rint(d)) {
                throw new McpToolValidationException("Argument '" + name + "' must be an integer");
            }
            if (d < min || d > max) {
                throw new McpToolValidationException("Argument '" + name + "' must be between " + min + " and " + max);
            }
            value = (int) d;
        } else if (raw instanceof String str && !str.isBlank()) {
            try {
                value = Integer.parseInt(str.trim());
            } catch (NumberFormatException ex) {
                throw new McpToolValidationException("Argument '" + name + "' must be an integer");
            }
        } else {
            throw new McpToolValidationException("Argument '" + name + "' must be an integer");
        }
        if (value < min || value > max) {
            throw new McpToolValidationException("Argument '" + name + "' must be between " + min + " and " + max);
        }
        return value;
    }

    private static String sanitizeName(String raw) {
        if (raw == null) {
            return "null";
        }
        String cleaned = CONTROL_CHARS.matcher(raw).replaceAll("");
        return cleaned.length() > 64 ? cleaned.substring(0, 64) : cleaned;
    }

    private static Map<String, Object> searchPublicEventsSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("q", Map.of("type", "string", "maxLength", MAX_TEXT_LENGTH));
        props.put("city", Map.of("type", "string", "maxLength", MAX_CITY_LENGTH));
        props.put("category", Map.of("type", "string", "format", "uuid"));
        props.put("from", Map.of("type", "string", "format", "date-time"));
        props.put("to", Map.of("type", "string", "format", "date-time"));
        props.put("minPrice", Map.of("type", "number", "minimum", 0));
        props.put("maxPrice", Map.of("type", "number", "minimum", 0));
        props.put("page", Map.of("type", "integer", "minimum", 0, "maximum", MAX_PAGE));
        props.put("size", Map.of("type", "integer", "minimum", 1, "maximum", MAX_SIZE));
        props.put("sort", Map.of("type", "string", "pattern", "^(startAt|price|title)(,(asc|desc))?$"));
        return Map.of(
                "type", "object",
                "properties", Map.copyOf(props),
                "required", List.of(),
                "additionalProperties", false);
    }

    private static Map<String, Object> getPublicEventSchema() {
        return Map.of(
                "type", "object",
                "properties", Map.of("eventId", Map.of("type", "string", "format", "uuid")),
                "required", List.of("eventId"),
                "additionalProperties", false);
    }

    private static Map<String, Object> getMyBookingsSchema() {
        return Map.of(
                "type", "object",
                "properties", Map.of(
                        "status", Map.of("type", "string", "enum", List.of("PENDING", "CONFIRMED", "CANCELLED", "EXPIRED")),
                        "limit", Map.of("type", "integer", "minimum", 1, "maximum", MAX_SIZE)),
                "required", List.of(),
                "additionalProperties", false);
    }

    private static Map<String, Object> getBookingStatusSchema() {
        return Map.of(
                "type", "object",
                "properties", Map.of("bookingId", Map.of("type", "string", "format", "uuid")),
                "required", List.of("bookingId"),
                "additionalProperties", false);
    }

    public record ToolDescriptor(
            String name,
            String description,
            boolean requiresDelegatedIdentity,
            List<String> requiredAuthorities,
            Map<String, Object> inputSchema) {
    }
}
