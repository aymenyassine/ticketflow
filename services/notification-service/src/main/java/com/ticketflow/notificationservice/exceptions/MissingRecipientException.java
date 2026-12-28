package com.ticketflow.notificationservice.exceptions;

public class MissingRecipientException extends RuntimeException {

    public MissingRecipientException(String message) {
        super(message);
    }
}
