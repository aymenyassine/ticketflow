package com.ticketflow.paymentservice.exceptions;

public class ResourceNotFoundException extends RuntimeException {

    public ResourceNotFoundException(String message) {
        super(message);
    }

    public ResourceNotFoundException(String type, Object id) {
        super(type + " " + id + " not found");
    }
}
