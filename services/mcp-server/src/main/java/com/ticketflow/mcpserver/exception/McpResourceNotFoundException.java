package com.ticketflow.mcpserver.exception;

public class McpResourceNotFoundException extends RuntimeException {
    public McpResourceNotFoundException(String message) {
        super(message);
    }
}
