package com.typeassist.app.mcp

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.typeassist.app.data.AppConfig
import com.typeassist.app.data.Snippet
import com.typeassist.app.data.Trigger
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Pure-Kotlin handler for TypeAssist's opt-in local MCP (Streamable HTTP JSON-RPC 2.0)
 * and REST management endpoints.
 *
 * Security model:
 * - All routes except `GET /health` and `OPTIONS` require a constant-time Bearer token check.
 * - Tools NEVER expose `apiKey`, `apiToken`, or `authToken`.
 * - Tools NEVER modify `provider`, `apiKey`, `customApiConfig`, `cloudflareConfig`,
 *   `localLlmConfig`, or `mcpServerConfig`.
 * - Every mutating operation saves a rollback snapshot before persisting.
 */
object LocalMcpProtocol {

    const val PROTOCOL_VERSION = "2025-03-26"
    const val MAX_SNIPPETS = 500
    const val MAX_TRIGGERS = 100
    const val MAX_VARIATIONS = 50
    const val MAX_TRIGGER_LENGTH = 32
    const val MAX_PROMPT_LENGTH = 4000
    const val MAX_TEXT_LENGTH = 8000

    private val gson: Gson = GsonBuilder().create()
    private val secureRandom = SecureRandom()

    interface ConfigStore {
        fun loadConfig(): AppConfig
        fun saveConfig(config: AppConfig, saveRollbackSnapshot: Boolean = true)
        fun rollbackConfig(): Boolean
    }

    data class HttpReply(
        val status: Int,
        val body: String,
        val contentType: String = "application/json; charset=utf-8"
    )

    fun generateSecureToken(): String {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun verifyBearerToken(authHeader: String?, expectedToken: String): Boolean {
        val expected = expectedToken.trim()
        if (expected.isEmpty() || authHeader.isNullOrBlank()) return false
        val trimmed = authHeader.trim()
        if (!trimmed.startsWith("Bearer ", ignoreCase = true)) return false
        val provided = trimmed.substring(7).trim()
        if (provided.isEmpty()) return false
        return MessageDigest.isEqual(
            expected.toByteArray(StandardCharsets.UTF_8),
            provided.toByteArray(StandardCharsets.UTF_8)
        )
    }

    fun handleHttpRequest(
        method: String,
        rawPath: String,
        authHeader: String?,
        body: String,
        expectedToken: String,
        store: ConfigStore
    ): HttpReply {
        val upperMethod = method.uppercase()
        if (upperMethod == "OPTIONS") {
            return HttpReply(204, "")
        }

        val path = rawPath.substringBefore('?')
        val query = if (rawPath.contains('?')) rawPath.substringAfter('?') else ""

        if (upperMethod == "GET" && path == "/health") {
            val res = JsonObject().apply {
                addProperty("status", "ok")
                addProperty("service", "typeassist-local-mcp")
            }
            return HttpReply(200, gson.toJson(res))
        }

        if (!verifyBearerToken(authHeader, expectedToken)) {
            return jsonError(401, "Unauthorized")
        }

        return when {
            upperMethod == "POST" && path == "/mcp" -> handleMcpJsonRpc(body, store)
            upperMethod == "GET" && path == "/v1/config/summary" -> {
                HttpReply(200, gson.toJson(buildConfigSummary(store.loadConfig())))
            }
            upperMethod == "GET" && path == "/v1/snippets" -> {
                HttpReply(200, gson.toJson(buildSnippetsJson(store.loadConfig())))
            }
            upperMethod == "POST" && path == "/v1/snippets" -> handleRestUpsertSnippet(body, store)
            upperMethod == "DELETE" && path == "/v1/snippets" -> handleRestDeleteSnippet(query, store)
            upperMethod == "GET" && path == "/v1/triggers" -> {
                HttpReply(200, gson.toJson(buildTriggersJson(store.loadConfig())))
            }
            upperMethod == "POST" && path == "/v1/triggers" -> handleRestUpsertTrigger(body, store)
            upperMethod == "POST" && path == "/v1/rollback" -> {
                val restored = store.rollbackConfig()
                val res = JsonObject().apply {
                    addProperty("rolledBack", restored)
                }
                HttpReply(if (restored) 200 else 404, gson.toJson(res))
            }
            else -> jsonError(404, "Not found")
        }
    }

    private fun handleMcpJsonRpc(body: String, store: ConfigStore): HttpReply {
        val req = try {
            JsonParser.parseString(body).asJsonObject
        } catch (_: Exception) {
            return HttpReply(200, gson.toJson(rpcError(JsonNull.INSTANCE, -32700, "Parse error")))
        }

        val id: JsonElement = if (req.has("id")) req.get("id") else JsonNull.INSTANCE
        val method = req.get("method")?.takeIf { it.isJsonPrimitive }?.asString ?: ""
        val params = req.get("params")?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()

        return when (method) {
            "initialize" -> {
                val result = JsonObject().apply {
                    addProperty("protocolVersion", PROTOCOL_VERSION)
                    add("capabilities", JsonObject().apply {
                        add("tools", JsonObject())
                    })
                    add("serverInfo", JsonObject().apply {
                        addProperty("name", "typeassist-local-mcp")
                        addProperty("version", "1.0.0")
                    })
                }
                HttpReply(200, gson.toJson(rpcSuccess(id, result)))
            }
            "notifications/initialized" -> HttpReply(202, "")
            "ping" -> HttpReply(200, gson.toJson(rpcSuccess(id, JsonObject())))
            "tools/list" -> {
                val result = JsonObject().apply {
                    add("tools", buildToolsList())
                }
                HttpReply(200, gson.toJson(rpcSuccess(id, result)))
            }
            "tools/call" -> {
                val toolName = params.get("name")?.takeIf { it.isJsonPrimitive }?.asString ?: ""
                val args = params.get("arguments")?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()
                val toolResult = executeTool(toolName, args, store)
                HttpReply(200, gson.toJson(rpcSuccess(id, toolResult)))
            }
            else -> HttpReply(200, gson.toJson(rpcError(id, -32601, "Method not found: $method")))
        }
    }

    private fun executeTool(name: String, args: JsonObject, store: ConfigStore): JsonObject {
        return try {
            when (name) {
                "get_config_summary" -> mcpTextResult(gson.toJson(buildConfigSummary(store.loadConfig())))
                "list_snippets" -> mcpTextResult(gson.toJson(buildSnippetsJson(store.loadConfig())))
                "upsert_snippet" -> {
                    val trigger = readRequiredString(args, "trigger")
                    val contents = readContentsList(args)
                    val updated = upsertSnippet(store, trigger, contents)
                    mcpTextResult(gson.toJson(JsonObject().apply {
                        addProperty("ok", true)
                        addProperty("trigger", trigger.trim())
                        addProperty("variationCount", contents.size)
                        addProperty("totalSnippets", updated.snippets.size)
                    }))
                }
                "delete_snippet" -> {
                    val trigger = readRequiredString(args, "trigger")
                    val removed = deleteSnippet(store, trigger)
                    mcpTextResult(gson.toJson(JsonObject().apply {
                        addProperty("ok", true)
                        addProperty("removed", removed)
                        addProperty("trigger", trigger.trim())
                    }))
                }
                "list_triggers" -> mcpTextResult(gson.toJson(buildTriggersJson(store.loadConfig())))
                "upsert_trigger" -> {
                    val pattern = readRequiredString(args, "pattern")
                    val prompt = readRequiredString(args, "prompt")
                    val updated = upsertTrigger(store, pattern, prompt)
                    mcpTextResult(gson.toJson(JsonObject().apply {
                        addProperty("ok", true)
                        addProperty("pattern", pattern.trim())
                        addProperty("totalTriggers", updated.triggers.size)
                    }))
                }
                "rollback_config" -> {
                    val rolledBack = store.rollbackConfig()
                    mcpTextResult(gson.toJson(JsonObject().apply {
                        addProperty("ok", rolledBack)
                        addProperty("rolledBack", rolledBack)
                    }), isError = !rolledBack)
                }
                else -> mcpTextResult("Unknown tool: $name", isError = true)
            }
        } catch (e: IllegalArgumentException) {
            mcpTextResult(e.message ?: "Invalid arguments", isError = true)
        } catch (e: Exception) {
            mcpTextResult("Tool execution failed: ${e.message}", isError = true)
        }
    }

    private fun handleRestUpsertSnippet(body: String, store: ConfigStore): HttpReply {
        return try {
            val obj = JsonParser.parseString(body).asJsonObject
            val trigger = readRequiredString(obj, "trigger")
            val contents = readContentsList(obj)
            val updated = upsertSnippet(store, trigger, contents)
            val res = JsonObject().apply {
                addProperty("ok", true)
                addProperty("trigger", trigger.trim())
                addProperty("totalSnippets", updated.snippets.size)
            }
            HttpReply(200, gson.toJson(res))
        } catch (e: IllegalArgumentException) {
            jsonError(400, e.message ?: "Invalid snippet payload")
        } catch (_: Exception) {
            jsonError(400, "Malformed JSON payload")
        }
    }

    private fun handleRestDeleteSnippet(query: String, store: ConfigStore): HttpReply {
        val trigger = parseQueryParam(query, "trigger")
            ?: return jsonError(400, "Missing 'trigger' query parameter")
        if (trigger.isBlank()) return jsonError(400, "Query parameter 'trigger' cannot be blank")
        val removed = deleteSnippet(store, trigger)
        val res = JsonObject().apply {
            addProperty("ok", true)
            addProperty("removed", removed)
            addProperty("trigger", trigger.trim())
        }
        return HttpReply(if (removed) 200 else 404, gson.toJson(res))
    }

    private fun handleRestUpsertTrigger(body: String, store: ConfigStore): HttpReply {
        return try {
            val obj = JsonParser.parseString(body).asJsonObject
            val pattern = readRequiredString(obj, "pattern")
            val prompt = readRequiredString(obj, "prompt")
            val updated = upsertTrigger(store, pattern, prompt)
            val res = JsonObject().apply {
                addProperty("ok", true)
                addProperty("pattern", pattern.trim())
                addProperty("totalTriggers", updated.triggers.size)
            }
            HttpReply(200, gson.toJson(res))
        } catch (e: IllegalArgumentException) {
            jsonError(400, e.message ?: "Invalid trigger payload")
        } catch (_: Exception) {
            jsonError(400, "Malformed JSON payload")
        }
    }

    private fun upsertSnippet(store: ConfigStore, rawTrigger: String, contents: List<String>): AppConfig {
        val trigger = rawTrigger.trim()
        require(trigger.isNotEmpty() && trigger.length <= MAX_TRIGGER_LENGTH) {
            "Snippet trigger must be 1..$MAX_TRIGGER_LENGTH characters"
        }
        require(contents.isNotEmpty() && contents.size <= MAX_VARIATIONS) {
            "Snippet contents must have 1..$MAX_VARIATIONS non-empty items"
        }
        val cleanContents = contents.map {
            val trimmed = it.trim()
            require(trimmed.isNotEmpty() && trimmed.length <= MAX_TEXT_LENGTH) {
                "Each snippet variation must be 1..$MAX_TEXT_LENGTH characters"
            }
            it
        }.toMutableList()

        val cfg = cloneConfig(store.loadConfig())
        val existingIdx = cfg.snippets.indexOfFirst { it.trigger == trigger }
        if (existingIdx >= 0) {
            cfg.snippets[existingIdx] = Snippet(trigger = trigger, content = "", contents = cleanContents)
        } else {
            require(cfg.snippets.size < MAX_SNIPPETS) { "Maximum snippet count ($MAX_SNIPPETS) reached" }
            cfg.snippets.add(Snippet(trigger = trigger, content = "", contents = cleanContents))
        }
        store.saveConfig(cfg, saveRollbackSnapshot = true)
        return cfg
    }

    private fun deleteSnippet(store: ConfigStore, rawTrigger: String): Boolean {
        val trigger = rawTrigger.trim()
        val cfg = cloneConfig(store.loadConfig())
        val removed = cfg.snippets.removeAll { it.trigger == trigger }
        if (removed) {
            store.saveConfig(cfg, saveRollbackSnapshot = true)
        }
        return removed
    }

    private fun upsertTrigger(store: ConfigStore, rawPattern: String, rawPrompt: String): AppConfig {
        val pattern = rawPattern.trim()
        val prompt = rawPrompt.trim()
        require(pattern.isNotEmpty() && pattern.length <= MAX_TRIGGER_LENGTH) {
            "Trigger pattern must be 1..$MAX_TRIGGER_LENGTH characters"
        }
        require(prompt.isNotEmpty() && prompt.length <= MAX_PROMPT_LENGTH) {
            "Trigger prompt must be 1..$MAX_PROMPT_LENGTH characters"
        }
        val cfg = cloneConfig(store.loadConfig())
        val existingIdx = cfg.triggers.indexOfFirst { it.pattern == pattern }
        if (existingIdx >= 0) {
            cfg.triggers[existingIdx] = Trigger(pattern = pattern, prompt = prompt)
        } else {
            require(cfg.triggers.size < MAX_TRIGGERS) { "Maximum trigger count ($MAX_TRIGGERS) reached" }
            cfg.triggers.add(Trigger(pattern = pattern, prompt = prompt))
        }
        store.saveConfig(cfg, saveRollbackSnapshot = true)
        return cfg
    }

    private fun buildConfigSummary(config: AppConfig): JsonObject {
        val providerConfigured = when (config.provider) {
            "gemini" -> config.apiKey.isNotBlank()
            "cloudflare" -> config.cloudflareConfig.accountId.isNotBlank() && config.cloudflareConfig.apiToken.isNotBlank()
            "custom" -> config.customApiConfig.baseUrl.isNotBlank()
            "local" -> config.localLlmConfig.modelPath.isNotBlank()
            else -> false
        }
        return JsonObject().apply {
            addProperty("isAppEnabled", config.isAppEnabled)
            addProperty("provider", config.provider)
            addProperty("model", config.model)
            addProperty("providerConfigured", providerConfigured)
            addProperty("snippetTriggerPrefix", config.snippetTriggerPrefix)
            addProperty("dateFormatPattern", config.dateFormatPattern)
            addProperty("timeFormatPattern", config.timeFormatPattern)
            addProperty("snippetCount", config.snippets.size)
            addProperty("triggerCount", config.triggers.size)
        }
    }

    private fun buildSnippetsJson(config: AppConfig): JsonObject {
        val arr = JsonArray()
        for (s in config.snippets) {
            val vars = JsonArray()
            val list = if (s.contents.isNotEmpty()) s.contents else if (s.content.isNotEmpty()) listOf(s.content) else emptyList()
            list.forEach { vars.add(it) }
            arr.add(JsonObject().apply {
                addProperty("trigger", s.trigger)
                add("contents", vars)
            })
        }
        return JsonObject().apply {
            addProperty("prefix", config.snippetTriggerPrefix)
            add("snippets", arr)
        }
    }

    private fun buildTriggersJson(config: AppConfig): JsonObject {
        val arr = JsonArray()
        for (t in config.triggers) {
            arr.add(JsonObject().apply {
                addProperty("pattern", t.pattern)
                addProperty("prompt", t.prompt)
            })
        }
        return JsonObject().apply {
            add("triggers", arr)
        }
    }

    private fun buildToolsList(): JsonArray {
        val tools = JsonArray()
        tools.add(toolDef(
            name = "get_config_summary",
            description = "Return a redacted summary of TypeAssist settings (never returns API keys or tokens).",
            properties = JsonObject(),
            required = emptyList()
        ))
        tools.add(toolDef(
            name = "list_snippets",
            description = "List all text-expander snippets and their prefix.",
            properties = JsonObject(),
            required = emptyList()
        ))
        tools.add(toolDef(
            name = "upsert_snippet",
            description = "Create or update a snippet with one or more text variations. Saves a rollback snapshot first.",
            properties = JsonObject().apply {
                add("trigger", propSchema("string", "Snippet shortcut trigger without prefix"))
                add("contents", JsonObject().apply {
                    addProperty("type", "array")
                    addProperty("description", "One or more replacement strings")
                    add("items", JsonObject().apply { addProperty("type", "string") })
                })
            },
            required = listOf("trigger", "contents")
        ))
        tools.add(toolDef(
            name = "delete_snippet",
            description = "Delete a snippet by trigger name. Saves a rollback snapshot first.",
            properties = JsonObject().apply {
                add("trigger", propSchema("string", "Snippet trigger to delete"))
            },
            required = listOf("trigger")
        ))
        tools.add(toolDef(
            name = "list_triggers",
            description = "List all configured AI command triggers.",
            properties = JsonObject(),
            required = emptyList()
        ))
        tools.add(toolDef(
            name = "upsert_trigger",
            description = "Create or update an AI trigger pattern and prompt. Saves a rollback snapshot first.",
            properties = JsonObject().apply {
                add("pattern", propSchema("string", "Trigger suffix such as .summary"))
                add("prompt", propSchema("string", "System instruction for the trigger"))
            },
            required = listOf("pattern", "prompt")
        ))
        tools.add(toolDef(
            name = "rollback_config",
            description = "Restore the configuration snapshot saved right before the previous MCP edit.",
            properties = JsonObject(),
            required = emptyList()
        ))
        return tools
    }

    private fun toolDef(
        name: String,
        description: String,
        properties: JsonObject,
        required: List<String>
    ): JsonObject {
        return JsonObject().apply {
            addProperty("name", name)
            addProperty("description", description)
            add("inputSchema", JsonObject().apply {
                addProperty("type", "object")
                add("properties", properties)
                if (required.isNotEmpty()) {
                    add("required", JsonArray().apply { required.forEach { add(it) } })
                }
            })
        }
    }

    private fun propSchema(type: String, description: String): JsonObject {
        return JsonObject().apply {
            addProperty("type", type)
            addProperty("description", description)
        }
    }

    private fun readRequiredString(obj: JsonObject, key: String): String {
        val el = obj.get(key) ?: throw IllegalArgumentException("Missing required field '$key'")
        if (!el.isJsonPrimitive || !el.asJsonPrimitive.isString) {
            throw IllegalArgumentException("Field '$key' must be a string")
        }
        val value = el.asString
        if (value.isBlank()) throw IllegalArgumentException("Field '$key' cannot be blank")
        return value
    }

    private fun readContentsList(obj: JsonObject): List<String> {
        val el = obj.get("contents") ?: throw IllegalArgumentException("Missing required field 'contents'")
        if (!el.isJsonArray) throw IllegalArgumentException("Field 'contents' must be an array of strings")
        val arr = el.asJsonArray
        return arr.map { item ->
            if (!item.isJsonPrimitive || !item.asJsonPrimitive.isString) {
                throw IllegalArgumentException("All items in 'contents' must be strings")
            }
            item.asString
        }
    }

    private fun parseQueryParam(query: String, key: String): String? {
        if (query.isBlank()) return null
        for (pair in query.split('&')) {
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val k = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8.name())
            if (k == key) {
                return URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8.name())
            }
        }
        return null
    }

    private fun cloneConfig(config: AppConfig): AppConfig {
        return gson.fromJson(gson.toJson(config), AppConfig::class.java)
    }

    private fun mcpTextResult(text: String, isError: Boolean = false): JsonObject {
        return JsonObject().apply {
            add("content", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("type", "text")
                    addProperty("text", text)
                })
            })
            if (isError) addProperty("isError", true)
        }
    }

    private fun rpcSuccess(id: JsonElement, result: JsonElement): JsonObject {
        return JsonObject().apply {
            addProperty("jsonrpc", "2.0")
            add("id", id)
            add("result", result)
        }
    }

    private fun rpcError(id: JsonElement, code: Int, message: String): JsonObject {
        return JsonObject().apply {
            addProperty("jsonrpc", "2.0")
            add("id", id)
            add("error", JsonObject().apply {
                addProperty("code", code)
                addProperty("message", message)
            })
        }
    }

    private fun jsonError(status: Int, message: String): HttpReply {
        val obj = JsonObject().apply { addProperty("error", message) }
        return HttpReply(status, gson.toJson(obj))
    }
}
