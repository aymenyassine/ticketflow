package com.ticketflow.notificationservice.channels;

import com.ticketflow.notificationservice.client.RecipientView;
import com.ticketflow.notificationservice.entities.NotificationChannel;
import com.ticketflow.notificationservice.entities.NotificationRequest;
import com.ticketflow.notificationservice.pdf.PdfDetails;

public interface NotificationChannelAdapter {

    NotificationChannel channel();

    void send(NotificationRequest request, RecipientView recipient);

    default void send(NotificationRequest request, RecipientView recipient, PdfDetails details) {
        send(request, recipient);
    }
}
