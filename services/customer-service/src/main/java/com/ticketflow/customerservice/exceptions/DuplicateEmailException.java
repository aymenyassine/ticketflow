package com.ticketflow.customerservice.exceptions;

public class DuplicateEmailException extends RuntimeException {

    public DuplicateEmailException(String email) {
        super("Profile conflicts with an existing record");
    }
}
