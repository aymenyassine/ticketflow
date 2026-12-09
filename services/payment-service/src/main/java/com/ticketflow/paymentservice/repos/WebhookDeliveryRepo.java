package com.ticketflow.paymentservice.repos;

import com.ticketflow.paymentservice.entities.WebhookDelivery;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WebhookDeliveryRepo extends JpaRepository<WebhookDelivery, String> {
}
