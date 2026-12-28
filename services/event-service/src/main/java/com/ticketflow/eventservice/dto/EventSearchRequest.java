package com.ticketflow.eventservice.dto;

import com.ticketflow.eventservice.exceptions.InvalidRequestException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/**
 * Validated input for the public catalogue search. Built from the raw query
 * parameters so that any unknown parameter is rejected with a 400 instead of
 * being silently ignored by Spring's binding.
 */
public record EventSearchRequest(
        String q, String city, UUID category,
        Instant from, Instant to, BigDecimal minPrice, BigDecimal maxPrice,
        int page, int size, String sortField, boolean sortDescending) {

    public static final int MAX_SIZE = 50;
    public static final int DEFAULT_SIZE = 20;
    static final Set<String> ALLOWED_PARAMETERS = Set.of(
            "q", "city", "category", "from", "to", "minPrice", "maxPrice", "page", "size", "sort");
    private static final Set<String> SORTABLE_FIELDS = Set.of("startAt", "price", "title");

    public static EventSearchRequest fromParameters(Map<String, String> parameters) {
        for (String name : parameters.keySet()) {
            if (!ALLOWED_PARAMETERS.contains(name))
                throw new InvalidRequestException("Unknown search parameter: " + name);
        }
        String q = text(parameters.get("q"));
        String city = text(parameters.get("city"));
        UUID category = uuid(parameters.get("category"));
        Instant from = instant(parameters.get("from"), "from");
        Instant to = instant(parameters.get("to"), "to");
        BigDecimal minPrice = decimal(parameters.get("minPrice"), "minPrice");
        BigDecimal maxPrice = decimal(parameters.get("maxPrice"), "maxPrice");
        if (from != null && to != null && from.isAfter(to))
            throw new InvalidRequestException("Parameter 'from' must not be after 'to'");
        if (minPrice != null && minPrice.signum() < 0)
            throw new InvalidRequestException("Parameter 'minPrice' must not be negative");
        if (maxPrice != null && maxPrice.signum() < 0)
            throw new InvalidRequestException("Parameter 'maxPrice' must not be negative");
        if (minPrice != null && maxPrice != null && minPrice.compareTo(maxPrice) > 0)
            throw new InvalidRequestException("Parameter 'minPrice' must not exceed 'maxPrice'");
        int page = nonNegativeInt(parameters.get("page"), "page", 0);
        int size = boundedSize(parameters.get("size"));
        SortCriteria sort = sort(parameters.get("sort"));
        return new EventSearchRequest(q, city, category, from, to, minPrice, maxPrice,
                page, size, sort.field(), sort.descending());
    }

    /** Deterministic ordering: the whitelisted field first, then the id as a stable tie-breaker. */
    public Pageable toPageable() {
        Sort.Direction direction = sortDescending ? Sort.Direction.DESC : Sort.Direction.ASC;
        return PageRequest.of(page, size, Sort.by(direction, entityProperty()).and(Sort.by("id")));
    }

    /** The public API exposes "startAt" while the JPA entity property is "startsAt". */
    private String entityProperty() {
        return "startAt".equals(sortField) ? "startsAt" : sortField;
    }

    private record SortCriteria(String field, boolean descending) {}

    private static SortCriteria sort(String raw) {
        if (raw == null || raw.isBlank()) return new SortCriteria("startAt", false);
        String[] parts = raw.split(",");
        if (parts.length > 2 || !SORTABLE_FIELDS.contains(parts[0].trim()))
            throw new InvalidRequestException("Unsupported sort: " + raw
                    + " (allowed fields: startAt, price, title)");
        boolean descending = false;
        if (parts.length == 2) {
            String direction = parts[1].trim().toLowerCase();
            if (direction.equals("desc")) descending = true;
            else if (!direction.equals("asc"))
                throw new InvalidRequestException("Unsupported sort direction: " + raw);
        }
        return new SortCriteria(parts[0].trim(), descending);
    }

    private static String text(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String trimmed = raw.trim();
        if (trimmed.length() > 200) throw new InvalidRequestException("Text filters are limited to 200 characters");
        return trimmed;
    }

    private static UUID uuid(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            throw new InvalidRequestException("Parameter 'category' must be a UUID");
        }
    }

    private static Instant instant(String raw, String name) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return Instant.parse(raw.trim());
        } catch (DateTimeParseException ex) {
            throw new InvalidRequestException("Parameter '" + name + "' must be an ISO-8601 instant");
        }
    }

    private static BigDecimal decimal(String raw, String name) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return new BigDecimal(raw.trim());
        } catch (NumberFormatException ex) {
            throw new InvalidRequestException("Parameter '" + name + "' must be a decimal number");
        }
    }

    private static int nonNegativeInt(String raw, String name, int fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            int value = Integer.parseInt(raw.trim());
            if (value < 0) throw new NumberFormatException();
            return value;
        } catch (NumberFormatException ex) {
            throw new InvalidRequestException("Parameter '" + name + "' must be a non-negative integer");
        }
    }

    private static int boundedSize(String raw) {
        int size = nonNegativeInt(raw, "size", DEFAULT_SIZE);
        if (size < 1 || size > MAX_SIZE)
            throw new InvalidRequestException("Parameter 'size' must be between 1 and " + MAX_SIZE);
        return size;
    }
}
