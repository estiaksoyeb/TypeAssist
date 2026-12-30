package com.typeassist.app.mcp

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.typeassist.app.data.AppConfig
import com.typeassist.app.data.CloudflareConfig
import com.typeassist.app.data.CustomApiConfig
import com.typeassist.app.data.McpServerConfig
import com.typeassist.app.data.Snippet
import com.typeassist.app.data.createDefaultConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalMcpProtocolTest {

    private class InMemoryStore(initial: AppConfig) : LocalMcpProtocol.ConfigStore {
        var current: AppConfig = initial
        var snapshot: AppConfig? = null

        override fun loadConfig(): AppConfig = current

        override fun saveConfig(config: AppConfig, saveRollbackSnapshot: Boolean) {
            if (saveRollbackSnapshot) {
                snapshot = current.copy(
                    snippets = current.snippets.map { it.copy(contents = it.contents.toMutableList()) }.toMutableList(),
                    triggers = current.triggers.map { it.copy() }.toMutableList()
                )
            }
            current = config
        }

        override fun rollbackConfig(): Boolean {
            val snap = snapshot ?: return false
            current = snap
            snapshot = null
            return true
        }
    }

    private fun testConfig(): AppConfig {
        return createDefaultConfig().copy(
            provider = "custom",
            apiKey = "SECRET_GEMINI_KEY",
            cloudflareConfig = CloudflareConfig(accountId = "acct", apiToken = "SECRET_CF_TOKEN"),
            customApiConfig = CustomApiConfig(baseUrl = "https://secret.example/v1", apiKey = "SECRET_CUSTOM_KEY"),
            mcpServerConfig = McpServerConfig(enabled = true, port = 8765, authToken = "TEST_MCP_TOKEN_123456")
        )
    }

    @Test
    fun testHealthEndpointWorksWithoutAuth() {
        val store = InMemoryStore(testConfig())
        val reply = LocalMcpProtocol.handleHttpRequest("GET", "/health", null, "", "TOKEN", store)
        assertEquals(200, reply.status)
        assertTrue(reply.body.contains("ok"))
        assertFalse(reply.body.contains("SECRET"))
    }

    @Test
    fun testBearerAuthRejectsInvalidAndMissingTokens() {
        val store = InMemoryStore(testConfig())
        assertEquals(401, LocalMcpProtocol.handleHttpRequest("GET", "/v1/snippets", null, "", "REAL_TOKEN", store).status)
        assertEquals(401, LocalMcpProtocol.handleHttpRequest("GET", "/v1/snippets", "Bearer WRONG", "", "REAL_TOKEN", store).status)
        assertEquals(200, LocalMcpProtocol.handleHttpRequest("GET", "/v1/snippets", "Bearer REAL_TOKEN", "", "REAL_TOKEN", store).status)
    }

    @Test
    fun testInitializeAndToolsListExposeAllSevenTools() {
        val store = InMemoryStore(testConfig())
        val initBody = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}"""
        val initReply = LocalMcpProtocol.handleHttpRequest("POST", "/mcp", "Bearer T", initBody, "T", store)
        assertEquals(200, initReply.status)
        assertTrue(initReply.body.contains(LocalMcpProtocol.PROTOCOL_VERSION))

        val listBody = """{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}"""
        val listReply = LocalMcpProtocol.handleHttpRequest("POST", "/mcp", "Bearer T", listBody, "T", store)
        val tools = JsonParser.parseString(listReply.body).asJsonObject
            .getAsJsonObject("result")
            .getAsJsonArray("tools")
        assertEquals(7, tools.size())
    }

    @Test
    fun testConfigSummaryNeverLeaksSecrets() {
        val store = InMemoryStore(testConfig())
        val callBody = """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"get_config_summary","arguments":{}}}"""
        val reply = LocalMcpProtocol.handleHttpRequest("POST", "/mcp", "Bearer T", callBody, "T", store)
        assertEquals(200, reply.status)
        assertFalse(reply.body.contains("SECRET_GEMINI_KEY"))
        assertFalse(reply.body.contains("SECRET_CF_TOKEN"))
        assertFalse(reply.body.contains("SECRET_CUSTOM_KEY"))
        assertFalse(reply.body.contains("TEST_MCP_TOKEN_123456"))
    }

    @Test
    fun testUpsertDeleteRollbackAndValidationViaMcp() {
        val initial = testConfig().copy(snippets = mutableListOf(Snippet("hi", contents = mutableListOf("Hello"))))
        val store = InMemoryStore(initial)

        val upsertArgs = JsonObject().apply {
            addProperty("trigger", "promo")
            add("contents", JsonArray().apply { add("20% off this weekend!") })
        }
        val upsertReq = JsonObject().apply {
            addProperty("jsonrpc", "2.0")
            addProperty("id", 4)
            addProperty("method", "tools/call")
            add("params", JsonObject().apply {
                addProperty("name", "upsert_snippet")
                add("arguments", upsertArgs)
            })
        }
        val upsertReply = LocalMcpProtocol.handleHttpRequest("POST", "/mcp", "Bearer T", upsertReq.toString(), "T", store)
        assertEquals(200, upsertReply.status)
        assertEquals(2, store.current.snippets.size)

        // Blank trigger rejected
        val badReq = """{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"upsert_snippet","arguments":{"trigger":"  ","contents":["x"]}}}"""
        val badReply = LocalMcpProtocol.handleHttpRequest("POST", "/mcp", "Bearer T", badReq, "T", store)
        assertTrue(JsonParser.parseString(badReply.body).asJsonObject.getAsJsonObject("result").get("isError").asBoolean)

        // Rollback restores pre-mutation state
        val rollbackReq = """{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"rollback_config","arguments":{}}}"""
        LocalMcpProtocol.handleHttpRequest("POST", "/mcp", "Bearer T", rollbackReq, "T", store)
        assertEquals(1, store.current.snippets.size)
        assertEquals("hi", store.current.snippets[0].trigger)
    }

    @Test
    fun testRestEndpointsMutateAndRollback() {
        val store = InMemoryStore(testConfig())
        val postReply = LocalMcpProtocol.handleHttpRequest(
            "POST",
            "/v1/snippets",
            "Bearer T",
            """{"trigger":"addr","contents":["123 Main St"]}""",
            "T",
            store
        )
        assertEquals(200, postReply.status)
        assertTrue(store.current.snippets.any { it.trigger == "addr" })

        val delReply = LocalMcpProtocol.handleHttpRequest(
            "DELETE",
            "/v1/snippets?trigger=addr",
            "Bearer T",
            "",
            "T",
            store
        )
        assertEquals(200, delReply.status)
        assertFalse(store.current.snippets.any { it.trigger == "addr" })

        val rbReply = LocalMcpProtocol.handleHttpRequest("POST", "/v1/rollback", "Bearer T", "", "T", store)
        assertEquals(200, rbReply.status)
        assertTrue(store.current.snippets.any { it.trigger == "addr" })
    }
}
