package com.ticketflow.eventservice.exceptions;

/** Rejection of a malformed or out-of-bounds request, mapped to HTTP 400. */
public class InvalidRequestException extends RuntimeException {
    public InvalidRequestException(String message) {
        super(message);
    }
}
