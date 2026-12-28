package com.ticketflow.mcpserver.controller;

import com.ticketflow.mcpserver.exception.McpDownstreamUnavailableException;
import com.ticketflow.mcpserver.exception.McpForbiddenException;
import com.ticketflow.mcpserver.exception.McpResourceNotFoundException;
import com.ticketflow.mcpserver.exception.McpToolValidationException;
import com.ticketflow.mcpserver.exception.McpUnauthorizedException;
import com.ticketflow.security.observability.CorrelationContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Maps MCP server exceptions to RFC 9457 ProblemDetail responses without
 * leaking stack traces, tokens, or downstream internals.
 */
@RestControllerAdvice
public class McpExceptionHandler {

    @ExceptionHandler(McpUnauthorizedException.class)
    ProblemDetail handleUnauthorized(McpUnauthorizedException ex) {
        return problem(HttpStatus.UNAUTHORIZED, "Unauthorized", ex.getMessage());
    }

    @ExceptionHandler(McpForbiddenException.class)
    ProblemDetail handleForbidden(McpForbiddenException ex) {
        return problem(HttpStatus.FORBIDDEN, "Forbidden", ex.getMessage());
    }

    @ExceptionHandler(McpToolValidationException.class)
    ProblemDetail handleValidation(McpToolValidationException ex) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid MCP Request", ex.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ProblemDetail handleUnreadableBody(HttpMessageNotReadableException ex) {
        return problem(HttpStatus.BAD_REQUEST, "Malformed Request Body", "Request body is invalid JSON");
    }

    @ExceptionHandler(McpResourceNotFoundException.class)
    ProblemDetail handleNotFound(McpResourceNotFoundException ex) {
        return problem(HttpStatus.NOT_FOUND, "Resource Not Found", ex.getMessage());
    }

    @ExceptionHandler(McpDownstreamUnavailableException.class)
    ProblemDetail handleDownstreamUnavailable(McpDownstreamUnavailableException ex) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "Downstream Service Unavailable", ex.getMessage());
    }

    private static ProblemDetail problem(HttpStatus status, String title, String detail) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setTitle(title);
        pd.setProperty("correlationId", CorrelationContext.currentOrGenerate());
        return pd;
    }
}
