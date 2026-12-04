package com.ticketflow.customerservice.dto;

import com.ticketflow.customerservice.entities.Customer;
import com.ticketflow.customerservice.entities.NotificationChannel;
import java.util.Map;

public record CustomerPreferencesResponse(String locale, boolean transactionalEmails,
        boolean informationalEmails, Map<NotificationChannel, Boolean> channels) {
    public static CustomerPreferencesResponse from(Customer customer) {
        var preferences = customer.getPreferences();
        return new CustomerPreferencesResponse(preferences.getLocale(),
                preferences.isTransactionalEmails(), preferences.isInformationalEmails(),
                customer.effectiveChannels());
    }
}
