package com.ticketflow.customerservice.dto;

import com.ticketflow.customerservice.entities.CustomerPreferences;

public record CustomerPreferencesResponse(String locale, boolean transactionalEmails, boolean informationalEmails) {
    public static CustomerPreferencesResponse from(CustomerPreferences preferences) {
        return new CustomerPreferencesResponse(preferences.getLocale(),
                preferences.isTransactionalEmails(), preferences.isInformationalEmails());
    }
}
