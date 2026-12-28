package com.ticketflow.mcpserver.exception;

public class McpForbiddenException extends RuntimeException {
    public McpForbiddenException(String message) {
        super(message);
    }
}
