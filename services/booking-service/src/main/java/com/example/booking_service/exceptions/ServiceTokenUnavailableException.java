package com.example.booking_service.exceptions;

/** The service token could not be obtained. The message never carries configuration or provider details. */
public class ServiceTokenUnavailableException extends RuntimeException {
    public ServiceTokenUnavailableException() { super("Service token is unavailable"); }
}
