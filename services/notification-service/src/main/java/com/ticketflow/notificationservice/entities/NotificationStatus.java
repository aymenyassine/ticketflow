package com.ticketflow.notificationservice.entities;

public enum NotificationStatus {
    PENDING,
    SENT,
    SKIPPED_OPT_OUT,
    FAILED,
    DLQ
}
