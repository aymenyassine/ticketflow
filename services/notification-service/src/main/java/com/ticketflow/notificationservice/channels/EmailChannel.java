package com.ticketflow.notificationservice.channels;

import com.ticketflow.notificationservice.client.RecipientView;
import com.ticketflow.notificationservice.entities.NotificationChannel;
import com.ticketflow.notificationservice.entities.NotificationRequest;
import com.ticketflow.notificationservice.exceptions.MissingRecipientException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class EmailChannel implements NotificationChannelAdapter {

    private static final Logger log = LoggerFactory.getLogger(EmailChannel.class);

    @Override
    public NotificationChannel channel() {
        return NotificationChannel.EMAIL;
    }

    @Override
    public void send(NotificationRequest request, RecipientView recipient) {
        if (recipient == null || recipient.email() == null || recipient.email().isBlank()) {
            throw new MissingRecipientException("Missing email recipient for event " + request.getEventId());
        }
        log.info("Simulated EMAIL notification sent eventId={} correlationId={} eventType={}",
                request.getEventId(), request.getCorrelationId(), request.getEventType());
    }
}
