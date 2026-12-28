# TicketFlow MCP Tool Server (`mcp-server`)

Stateless Model Context Protocol (MCP) tool server exposing a strictly allowlisted set of read-only TicketFlow tools:

- **Public tools** (no personal scope required):
  - `search_public_events`
  - `get_public_event`
- **Personal tools** (require `ROLE_CLIENT` + delegated JWT identity + `SCOPE_customer:self` or `SCOPE_mcp:read`):
  - `get_my_bookings`
  - `get_booking_status`

## Endpoints

- `GET /api/v1/mcp/tools` — Lists allowlisted tools and their strict JSON schemas (`additionalProperties: false`).
- `POST /api/v1/mcp/tools/{toolName}` — Invokes an allowlisted tool with validated arguments.
- `POST /mcp` — JSON-RPC 2.0 MCP endpoint supporting `tools/list` and `tools/call`.
- `GET /actuator/health` — Public health endpoint (`show-details=never`).
- `GET /actuator/metrics`, `GET /actuator/circuitbreakers` — Restricted to `ROLE_ADMIN`.
