# Local MCP & REST Server

TypeAssist includes an **opt-in** embedded HTTP server that exposes both:
- A **Model Context Protocol (MCP)** endpoint (`POST /mcp`, JSON-RPC 2.0, Streamable HTTP) for managing snippets and triggers in natural language from Claude, Cursor, Antigravity, or any MCP-compatible assistant.
- Lightweight **REST endpoints** (`/v1/config/summary`, `/v1/snippets`, `/v1/triggers`, `/v1/rollback`).

No extra Gradle dependencies are required (implemented with JDK `ServerSocket` + existing `Gson`).

## Enabling

1. Open **TypeAssist → Settings → General → Local MCP & API Server**.
2. Toggle **Enable Local MCP Server** ON (a 256-bit Bearer token is generated automatically).
3. Keep **Expose on LAN / Tailscale** OFF for loopback-only (`127.0.0.1`), or turn it ON to connect from another trusted device on your local network or Tailscale mesh.
4. Tap **Copy Config** to copy the endpoint URL and Bearer token.

## Security Model

- **Disabled by default.**
- **Constant-time Bearer token check** on every endpoint except `GET /health` (which exposes no config).
- **Secret redaction:** `get_config_summary` never returns `apiKey`, `apiToken`, or `authToken`.
- **No provider hijacking:** MCP/REST tools cannot change `provider`, `baseUrl`, `apiKey`, or server settings.
- **Automatic rollback snapshot:** Every mutating tool call saves the previous config before writing; use `rollback_config` or the **Rollback Last AI Change** button in Settings to revert in one tap.

## Available MCP Tools

| Tool | Purpose |
| :--- | :--- |
| `get_config_summary` | Returns redacted status and counts (never returns keys/tokens) |
| `list_snippets` | Lists all snippets and active prefix |
| `upsert_snippet` | Creates or updates a snippet (`trigger`, `contents[]`) |
| `delete_snippet` | Removes a snippet by trigger |
| `list_triggers` | Lists all AI command triggers |
| `upsert_trigger` | Creates or updates a trigger (`pattern`, `prompt`) |
| `rollback_config` | Restores the previous config snapshot |

## REST Examples

```bash
# Health check (no auth)
curl http://<PHONE_IP>:8765/health

# List snippets
curl -H "Authorization: Bearer <TOKEN>" http://<PHONE_IP>:8765/v1/snippets

# Upsert a snippet
curl -X POST \
  -H "Authorization: Bearer <TOKEN>" \
  -H "Content-Type: application/json" \
  -d '{"trigger":"promo","contents":["20% off this weekend!"]}' \
  http://<PHONE_IP>:8765/v1/snippets

# Roll back last change
curl -X POST -H "Authorization: Bearer <TOKEN>" http://<PHONE_IP>:8765/v1/rollback
```
