package com.ticketflow.customerservice.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

@Embeddable
public class CustomerPreferences {
    @Column(name = "preferred_locale", nullable = false, length = 10)
    private String locale = "fr";

    @Column(nullable = false)
    private boolean transactionalEmails = true;

    @Column(nullable = false)
    private boolean informationalEmails = false;

    public void update(String locale, boolean transactionalEmails, boolean informationalEmails) {
        this.locale = locale;
        this.transactionalEmails = transactionalEmails;
        this.informationalEmails = informationalEmails;
    }

    public void disableEmails() {
        transactionalEmails = false;
        informationalEmails = false;
    }

    public boolean allows(NotificationPurpose purpose) {
        return switch (purpose) {
            case TRANSACTIONAL -> transactionalEmails;
            case INFORMATIONAL -> informationalEmails;
        };
    }

    public String getLocale() { return locale; }
    public boolean isTransactionalEmails() { return transactionalEmails; }
    public boolean isInformationalEmails() { return informationalEmails; }
}
