package com.ticketflow.mcpserver.client.view;

import java.util.List;

public record PublicEventPageView(
        List<PublicEventSummaryView> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        String sort) {
}
