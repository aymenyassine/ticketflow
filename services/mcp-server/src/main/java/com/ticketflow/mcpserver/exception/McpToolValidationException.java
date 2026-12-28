package com.ticketflow.mcpserver.exception;

public class McpToolValidationException extends RuntimeException {
    private final String reasonCode;

    public McpToolValidationException(String message) {
        this("VALIDATION", message);
    }

    public McpToolValidationException(String reasonCode, String message) {
        super(message);
        this.reasonCode = reasonCode;
    }

    public String reasonCode() {
        return reasonCode;
    }
}
