package com.ticketflow.kafka.exceptions;

public class RetryableEventException extends RuntimeException {
    public RetryableEventException(String message, Throwable cause) { super(message, cause); }
}
