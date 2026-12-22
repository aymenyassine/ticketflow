package com.ticketflow.notificationservice.channels;

import com.ticketflow.notificationservice.client.RecipientView;
import com.ticketflow.notificationservice.entities.NotificationChannel;
import com.ticketflow.notificationservice.entities.NotificationRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class InAppChannel implements NotificationChannelAdapter {

    private static final Logger log = LoggerFactory.getLogger(InAppChannel.class);

    @Override
    public NotificationChannel channel() {
        return NotificationChannel.IN_APP;
    }

    @Override
    public void send(NotificationRequest request, RecipientView recipient) {
        log.info("Simulated IN_APP notification stored eventId={} correlationId={} eventType={}",
                request.getEventId(), request.getCorrelationId(), request.getEventType());
    }
}
