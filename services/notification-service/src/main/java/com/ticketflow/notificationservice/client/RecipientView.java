package com.ticketflow.notificationservice.client;

public record RecipientView(String email, String telegramRecipient, Long customerId) {
}
