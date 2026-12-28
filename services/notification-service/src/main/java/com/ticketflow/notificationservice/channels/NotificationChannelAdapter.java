package com.ticketflow.notificationservice.channels;

import com.ticketflow.notificationservice.client.RecipientView;
import com.ticketflow.notificationservice.entities.NotificationChannel;
import com.ticketflow.notificationservice.entities.NotificationRequest;

public interface NotificationChannelAdapter {

    NotificationChannel channel();

    void send(NotificationRequest request, RecipientView recipient);
}
