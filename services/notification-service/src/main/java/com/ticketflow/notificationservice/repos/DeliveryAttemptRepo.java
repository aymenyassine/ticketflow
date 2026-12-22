package com.ticketflow.notificationservice.repos;

import com.ticketflow.notificationservice.entities.DeliveryAttempt;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeliveryAttemptRepo extends JpaRepository<DeliveryAttempt, UUID> {

    int countByNotificationRequestId(UUID notificationRequestId);

    List<DeliveryAttempt> findByNotificationRequestIdOrderByAttemptNoAsc(UUID notificationRequestId);
}
