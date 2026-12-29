package com.ticketflow.mcpserver;

import com.ticketflow.mcpserver.exception.McpToolValidationException;
import com.ticketflow.mcpserver.tool.ToolSchemaRegistry;
import org.junit.jupiter.api.Test;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import static org.junit.jupiter.api.Assertions.*;

/** TF-032 release smoke; live transport and security are covered by McpServerIntegrationTest. */
class McpReleaseSmokeTest {
    private final ToolSchemaRegistry registry = new ToolSchemaRegistry();

    @Test
    void exposesOnlyTheApprovedAllowlistWithSchemas() {
        var tools = registry.listTools();
        assertEquals(Set.of("search_public_events", "get_public_event", "get_my_bookings", "get_booking_status"),
                tools.stream().map(ToolSchemaRegistry.ToolDescriptor::name).collect(Collectors.toSet()));
        tools.forEach(tool -> {
            assertNotNull(tool.inputSchema());
            assertEquals(Boolean.FALSE, tool.inputSchema().get("additionalProperties"));
        });
    }

    @Test
    void rejectsUnknownToolAndInvalidArguments() {
        assertThrows(McpToolValidationException.class, () -> registry.requireAllowedTool("create_booking"));
        var status = registry.requireAllowedTool("get_booking_status");
        assertThrows(McpToolValidationException.class, () -> registry.validateArguments(status, Map.of()));
        assertThrows(McpToolValidationException.class, () -> registry.validateArguments(status,
                Map.of("bookingId", UUID.randomUUID().toString(), "customerId", 7)));
    }
}
