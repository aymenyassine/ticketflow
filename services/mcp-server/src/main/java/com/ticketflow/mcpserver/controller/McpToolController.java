package com.ticketflow.mcpserver.controller;

import com.ticketflow.mcpserver.exception.McpToolValidationException;
import com.ticketflow.mcpserver.tool.McpToolEndpoint;
import com.ticketflow.mcpserver.tool.McpToolEndpoint.McpToolResult;
import com.ticketflow.mcpserver.tool.ToolSchemaRegistry.ToolDescriptor;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Exposes REST tool endpoints (/api/v1/mcp/tools) and JSON-RPC 2.0 MCP transport (/mcp).
 */
@RestController
public class McpToolController {

    private final McpToolEndpoint endpoint;
    private final ObjectMapper objectMapper;

    public McpToolController(McpToolEndpoint endpoint, ObjectMapper objectMapper) {
        this.endpoint = endpoint;
        this.objectMapper = objectMapper;
    }

    @GetMapping("/api/v1/mcp/tools")
    public List<ToolDescriptor> listTools(Authentication authentication) {
        return endpoint.listTools(authentication);
    }

    @PostMapping(path = "/api/v1/mcp/tools/{toolName}", produces = MediaType.APPLICATION_JSON_VALUE)
    public McpToolResult invokeTool(
            @PathVariable String toolName,
            @RequestBody(required = false) Map<String, Object> arguments,
            Authentication authentication) {
        return endpoint.invoke(toolName, arguments == null ? Map.of() : arguments, authentication);
    }

    @PostMapping(path = "/mcp", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> handleJsonRpc(
            @RequestBody JsonRpcRequest request,
            Authentication authentication) {
        if (request == null || !"2.0".equals(request.jsonrpc()) || request.method() == null || request.method().isBlank()) {
            throw new McpToolValidationException("INVALID_JSONRPC", "Invalid JSON-RPC 2.0 request");
        }
        return switch (request.method()) {
            case "tools/list" -> {
                List<Map<String, Object>> tools = endpoint.listTools(authentication).stream()
                        .map(t -> Map.<String, Object>of(
                                "name", t.name(),
                                "description", t.description(),
                                "inputSchema", t.inputSchema()))
                        .toList();
                yield jsonRpcSuccess(request.id(), Map.of("tools", tools));
            }
            case "tools/call" -> {
                Map<String, Object> params = request.params() == null ? Map.of() : request.params();
                Object rawName = params.get("name");
                if (!(rawName instanceof String name) || name.isBlank()) {
                    throw new McpToolValidationException("INVALID_JSONRPC", "Missing tool 'name' in params");
                }
                Map<String, Object> arguments = extractArguments(params.get("arguments"));
                McpToolResult result = endpoint.invoke(name, arguments, authentication);
                String serialized = serializeResult(result.data());
                Map<String, Object> callResult = new LinkedHashMap<>();
                callResult.put("content", List.of(Map.of("type", "text", "text", serialized)));
                callResult.put("structuredContent", result.data());
                callResult.put("isError", false);
                yield jsonRpcSuccess(request.id(), callResult);
            }
            default -> throw new McpToolValidationException("UNSUPPORTED_METHOD", "Unsupported MCP method");
        };
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> extractArguments(Object rawArgs) {
        if (rawArgs == null) {
            return Map.of();
        }
        if (rawArgs instanceof Map<?, ?> map) {
            Map<String, Object> typed = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key)) {
                    throw new McpToolValidationException("Argument keys must be strings");
                }
                typed.put(key, entry.getValue());
            }
            return typed;
        }
        throw new McpToolValidationException("Tool 'arguments' must be a JSON object");
    }

    private String serializeResult(Object data) {
        try {
            return objectMapper.writeValueAsString(data);
        } catch (JacksonException ex) {
            return String.valueOf(data);
        }
    }

    private static Map<String, Object> jsonRpcSuccess(Object id, Object result) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("result", result);
        return response;
    }

    public record JsonRpcRequest(String jsonrpc, Object id, String method, Map<String, Object> params) {
    }
}
