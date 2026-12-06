package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.dto.EventSearchRequest;
import com.ticketflow.eventservice.entities.Event;
import com.ticketflow.eventservice.entities.EventStatus;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Composable JPA criteria for the public catalogue. The PUBLISHED predicate is
 * always applied at the query level, never filtered in memory afterwards.
 */
public final class EventSpecifications {

    private EventSpecifications() {}

    public static Specification<Event> publishedSearch(EventSearchRequest request) {
        List<Specification<Event>> parts = new ArrayList<>();
        parts.add(isPublished());
        for (Specification<Event> filter : Arrays.asList(textMatches(request.q()), cityMatches(request.city()),
                categoryMatches(request.category()), withinPeriod(request.from(), request.to()),
                withinPriceRange(request.minPrice(), request.maxPrice()))) {
            if (filter != null) parts.add(filter);
        }
        Specification<Event> combined = parts.get(0);
        for (int i = 1; i < parts.size(); i++) combined = combined.and(parts.get(i));
        return combined;
    }

    static Specification<Event> isPublished() {
        return (root, query, cb) -> cb.equal(root.get("status"), EventStatus.PUBLISHED);
    }

    static Specification<Event> textMatches(String q) {
        if (q == null) return null;
        String pattern = '%' + q.toLowerCase() + '%';
        return (root, query, cb) -> cb.or(
                cb.like(cb.lower(root.get("title")), pattern),
                cb.like(cb.lower(root.get("description")), pattern));
    }

    static Specification<Event> cityMatches(String city) {
        if (city == null) return null;
        return (root, query, cb) -> cb.equal(
                cb.lower(root.get("catalogueVenue").get("city")), city.toLowerCase());
    }

    static Specification<Event> categoryMatches(Object categoryId) {
        if (categoryId == null) return null;
        return (root, query, cb) -> cb.equal(root.get("category").get("id"), categoryId);
    }

    static Specification<Event> withinPeriod(java.time.Instant from, java.time.Instant to) {
        if (from == null && to == null) return null;
        return (root, query, cb) -> {
            List<Predicate> bounds = new ArrayList<>();
            if (from != null) bounds.add(cb.greaterThanOrEqualTo(root.get("startsAt"), from));
            if (to != null) bounds.add(cb.lessThanOrEqualTo(root.get("startsAt"), to));
            return cb.and(bounds.toArray(Predicate[]::new));
        };
    }

    static Specification<Event> withinPriceRange(java.math.BigDecimal min, java.math.BigDecimal max) {
        if (min == null && max == null) return null;
        return (root, query, cb) -> {
            List<Predicate> bounds = new ArrayList<>();
            if (min != null) bounds.add(cb.greaterThanOrEqualTo(root.get("price"), min));
            if (max != null) bounds.add(cb.lessThanOrEqualTo(root.get("price"), max));
            return cb.and(bounds.toArray(Predicate[]::new));
        };
    }
}
