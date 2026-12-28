package com.ticketflow.mcpserver.tool;

import com.ticketflow.mcpserver.client.McpDownstreamService;
import com.ticketflow.mcpserver.exception.McpDownstreamUnavailableException;
import com.ticketflow.mcpserver.exception.McpForbiddenException;
import com.ticketflow.mcpserver.exception.McpResourceNotFoundException;
import com.ticketflow.mcpserver.exception.McpToolValidationException;
import com.ticketflow.mcpserver.exception.McpUnauthorizedException;
import com.ticketflow.mcpserver.security.DelegatedIdentity;
import com.ticketflow.mcpserver.security.ToolAuthorizationService;
import com.ticketflow.mcpserver.tool.ToolSchemaRegistry.ToolDescriptor;
import com.ticketflow.security.audit.AuditService;
import com.ticketflow.security.observability.CorrelationContext;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

/**
 * Central MCP tool execution endpoint coordinating allowlist validation,
 * delegated JWT authorization, downstream execution, and sanitized audit logging.
 */
@Service
public class McpToolEndpoint {

    private final ToolSchemaRegistry registry;
    private final ToolAuthorizationService authorizationService;
    private final McpDownstreamService downstreamService;
    private final AuditService auditService;

    public McpToolEndpoint(
            ToolSchemaRegistry registry,
            ToolAuthorizationService authorizationService,
            McpDownstreamService downstreamService,
            AuditService auditService) {
        this.registry = registry;
        this.authorizationService = authorizationService;
        this.downstreamService = downstreamService;
        this.auditService = auditService;
    }

    public List<ToolDescriptor> listTools(Authentication authentication) {
        String actor = authorizationService.actorName(authentication);
        auditService.recordSuccess(actor, "MCP_TOOLS_LIST", "allowlist");
        return registry.listTools();
    }

    public McpToolResult invoke(String toolName, Map<String, Object> arguments, Authentication authentication) {
        long startNanos = System.nanoTime();
        String actor = authorizationService.actorName(authentication);
        String resource = sanitizeToolResource(toolName);
        String correlationId = CorrelationContext.currentOrGenerate();

        try {
            ToolDescriptor tool = registry.requireAllowedTool(toolName);
            resource = tool.name();
            Optional<DelegatedIdentity> identity = authorizationService.authorize(tool, authentication);
            Map<String, Object> validatedArgs = registry.validateArguments(tool, arguments);

            Object data = dispatch(tool.name(), validatedArgs, identity.orElse(null));
            long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            auditService.record(actor, "MCP_TOOL_CALL", resource, "SUCCESS");
            return new McpToolResult(tool.name(), data, durationMs, correlationId);
        } catch (McpUnauthorizedException ex) {
            auditService.record(actor, "MCP_TOOL_CALL", resource, "FAILURE:UNAUTHORIZED");
            throw ex;
        } catch (McpForbiddenException ex) {
            auditService.record(actor, "MCP_TOOL_CALL", resource, "FAILURE:FORBIDDEN");
            throw ex;
        } catch (McpToolValidationException ex) {
            auditService.record(actor, "MCP_TOOL_CALL", resource, "FAILURE:" + ex.reasonCode());
            throw ex;
        } catch (McpResourceNotFoundException ex) {
            auditService.record(actor, "MCP_TOOL_CALL", resource, "FAILURE:NOT_FOUND");
            throw ex;
        } catch (McpDownstreamUnavailableException ex) {
            auditService.record(actor, "MCP_TOOL_CALL", resource, "FAILURE:DOWNSTREAM_UNAVAILABLE");
            throw ex;
        }
    }

    private Object dispatch(String toolName, Map<String, Object> args, DelegatedIdentity identity) {
        return switch (toolName) {
            case ToolSchemaRegistry.SEARCH_PUBLIC_EVENTS -> downstreamService.searchPublicEvents(args);
            case ToolSchemaRegistry.GET_PUBLIC_EVENT ->
                    downstreamService.getPublicEvent((UUID) args.get("eventId"));
            case ToolSchemaRegistry.GET_MY_BOOKINGS -> downstreamService.getMyBookings(
                    identity.bearerToken(),
                    (String) args.get("status"),
                    (Integer) args.get("limit"));
            case ToolSchemaRegistry.GET_BOOKING_STATUS -> downstreamService.getBookingStatus(
                    (UUID) args.get("bookingId"),
                    identity.bearerToken());
            default -> throw new McpToolValidationException("UNKNOWN_TOOL", "Unsupported tool");
        };
    }

    private static String sanitizeToolResource(String toolName) {
        return AuditService.sanitize(toolName, 64, "unknown");
    }

    public record McpToolResult(
            String tool,
            Object data,
            long durationMs,
            String correlationId) {
    }
}
