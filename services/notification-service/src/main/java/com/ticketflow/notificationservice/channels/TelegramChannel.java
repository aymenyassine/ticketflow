package com.ticketflow.notificationservice.channels;

import com.ticketflow.notificationservice.client.RecipientView;
import com.ticketflow.notificationservice.entities.NotificationChannel;
import com.ticketflow.notificationservice.entities.NotificationRequest;
import com.ticketflow.notificationservice.exceptions.MissingRecipientException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class TelegramChannel implements NotificationChannelAdapter {

    private static final Logger log = LoggerFactory.getLogger(TelegramChannel.class);

    @Override
    public NotificationChannel channel() {
        return NotificationChannel.TELEGRAM;
    }

    @Override
    public void send(NotificationRequest request, RecipientView recipient) {
        if (recipient == null || recipient.telegramRecipient() == null || recipient.telegramRecipient().isBlank()) {
            throw new MissingRecipientException("Missing telegram recipient for event " + request.getEventId());
        }
        log.info("Simulated TELEGRAM notification sent eventId={} correlationId={} eventType={}",
                request.getEventId(), request.getCorrelationId(), request.getEventType());
    }
}
