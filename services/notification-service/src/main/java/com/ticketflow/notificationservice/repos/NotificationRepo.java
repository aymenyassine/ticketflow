package com.ticketflow.notificationservice.repos;

import com.ticketflow.notificationservice.entities.NotificationChannel;
import com.ticketflow.notificationservice.entities.NotificationRequest;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificationRepo extends JpaRepository<NotificationRequest, UUID> {

    Optional<NotificationRequest> findByEventIdAndChannel(UUID eventId, NotificationChannel channel);

    List<NotificationRequest> findByCustomerIdOrderByCreatedAtDesc(Long customerId);

    List<NotificationRequest> findByEventId(UUID eventId);
}
