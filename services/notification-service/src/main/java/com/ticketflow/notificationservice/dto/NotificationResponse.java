package com.ticketflow.notificationservice.dto;

import com.ticketflow.notificationservice.entities.NotificationChannel;
import com.ticketflow.notificationservice.entities.NotificationPurpose;
import com.ticketflow.notificationservice.entities.NotificationRequest;
import com.ticketflow.notificationservice.entities.NotificationStatus;
import java.time.Instant;
import java.util.UUID;

public record NotificationResponse(
        UUID id,
        UUID eventId,
        String eventType,
        NotificationChannel channel,
        NotificationPurpose purpose,
        NotificationStatus status,
        UUID correlationId,
        String subject,
        Instant createdAt,
        Instant sentAt) {

    public static NotificationResponse from(NotificationRequest request) {
        return new NotificationResponse(
                request.getId(),
                request.getEventId(),
                request.getEventType(),
                request.getChannel(),
                request.getPurpose(),
                request.getStatus(),
                request.getCorrelationId(),
                request.getSubject(),
                request.getCreatedAt(),
                request.getSentAt());
    }
}
