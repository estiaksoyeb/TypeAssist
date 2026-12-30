# Remote Config Sync

TypeAssist includes an **opt-in** pull-sync client for keeping snippets, triggers, and formatting patterns synchronized across one or multiple Android devices from any HTTPS endpoint (for example, a Cloudflare Worker, static CDN JSON bundle, or self-hosted MCP server that publishes versioned snapshots).

No extra Gradle dependencies are required (reuses existing `OkHttpClient` and `Gson`).

## Security Model

- **Disabled by default.**
- **HTTPS required** (plaintext `http://` is permitted only for `127.0.0.1` and `localhost` testing).
- **Strict declarative allowlist:** remote bundles can only update `snippets`, `triggers`, `inlineCommands`, `dateFormatPattern`, `timeFormatPattern`, and `snippetTriggerPrefix`.
- **Zero credential hijacking:** remote payloads **cannot** alter `provider`, `apiKey`, `model`, `customApiConfig`, `cloudflareConfig`, `localLlmConfig`, or `remoteSyncConfig`.
- **Conditional polling (`ETag` / `304 Not Modified`)** minimizes bandwidth and battery usage.
- **One-tap rollback:** every update saves a snapshot in local preferences before applying changes.

## Bundle Format (`schemaVersion: 1`)

```json
{
  "schemaVersion": 1,
  "snippetTriggerPrefix": "..",
  "dateFormatPattern": "yyyy-MM-dd",
  "timeFormatPattern": "yyyy-MM-dd HH:mm",
  "snippets": [
    {
      "trigger": "hours",
      "contents": ["We are open Mon–Fri, 9:00 AM – 6:00 PM."]
    }
  ],
  "triggers": [
    {
      "pattern": ".summary",
      "prompt": "Summarize in two concise bullet points."
    }
  ],
  "inlineCommands": []
}
```

## Pairing With an External MCP Server

A natural workflow for teams or multi-device setups is:
1. Run a lightweight MCP server (e.g., on Cloudflare Workers + KV/D1) that accepts natural-language updates from an AI assistant and publishes the validated `schemaVersion: 1` JSON bundle with an `ETag` header.
2. Configure each Android device in **Settings → General → Remote Config Sync** with the HTTPS endpoint and read-only Bearer token.
3. Updates propagate automatically at the selected interval (`15m`, `30m`, `60m`, or `6h`) or immediately via **Sync Now**.
