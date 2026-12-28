package com.ticketflow.mcpserver.exception;

public class McpUnauthorizedException extends RuntimeException {
    public McpUnauthorizedException(String message) {
        super(message);
    }
}
