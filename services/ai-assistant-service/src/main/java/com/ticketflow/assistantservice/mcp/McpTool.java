package com.ticketflow.assistantservice.mcp;

import java.util.Map;

/**
 * TF-029 — Résultat d'un appel MCP tool.
 */
public record McpTool(String name, String description, boolean requiresIdentity) {

    /** Représentation d'une réponse outil validée. */
    public record ToolResult(String toolName, Object data, boolean success, String errorMessage) {
        public static ToolResult ok(String toolName, Object data) {
            return new ToolResult(toolName, data, true, null);
        }
        public static ToolResult error(String toolName, String message) {
            return new ToolResult(toolName, null, false, message);
        }
    }

    /** Arguments d'appel validés. */
    public record ToolCall(String toolName, Map<String, Object> arguments, String delegatedIdentity) {}
}
