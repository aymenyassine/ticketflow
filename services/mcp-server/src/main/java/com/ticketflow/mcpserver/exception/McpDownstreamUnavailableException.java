package com.ticketflow.mcpserver.exception;

public class McpDownstreamUnavailableException extends RuntimeException {
    public McpDownstreamUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
