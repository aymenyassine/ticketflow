package com.ticketflow.kafka.constants;

public final class KafkaTopics {
    private KafkaTopics() {}
    public static final String EVENT = "event.events.v1";
    public static final String BOOKING = "booking.events.v1";
    public static final String PAYMENT = "payment.events.v1";
    public static final String PAYMENT_OUTBOX_DLQ = "payment.events.v1.dlq";
    public static final String TICKET = "ticket.events.v1";
    public static final String NOTIFICATION_REQUESTS = "notification.requests.v1";
}
