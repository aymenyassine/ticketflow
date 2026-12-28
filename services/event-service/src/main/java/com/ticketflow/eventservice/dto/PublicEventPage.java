package com.ticketflow.eventservice.dto;

import java.util.List;

/** Page wrapper for the public catalogue search. */
public record PublicEventPage(
        List<PublicEventResponse> content,
        int page, int size, long totalElements, int totalPages,
        String sort) {

    public static PublicEventPage of(org.springframework.data.domain.Page<PublicEventResponse> page, String sort) {
        return new PublicEventPage(page.getContent(), page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages(), sort);
    }
}
