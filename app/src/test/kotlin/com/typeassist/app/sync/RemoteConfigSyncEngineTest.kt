package com.typeassist.app.sync

import com.typeassist.app.data.CloudflareConfig
import com.typeassist.app.data.CustomApiConfig
import com.typeassist.app.data.Snippet
import com.typeassist.app.data.Trigger
import com.typeassist.app.data.createDefaultConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteConfigSyncEngineTest {

    @Test
    fun testValidPayloadMergesDeclarativeFields() {
        val current = createDefaultConfig()
        val payload = """
            {
              "schemaVersion": 1,
              "snippetTriggerPrefix": "/",
              "dateFormatPattern": "dd/MM/yyyy",
              "snippets": [
                {"trigger": "hi", "contents": ["Hello there!"]},
                {"trigger": "legacy", "content": "Legacy format"}
              ],
              "triggers": [
                {"pattern": ".sum", "prompt": "Summarize in 2 lines."}
              ]
            }
        """.trimIndent()

        val result = RemoteConfigSyncEngine.applyPayload(current, payload)
        assertTrue(result is RemoteConfigSyncEngine.MergeResult.Updated)
        val updated = (result as RemoteConfigSyncEngine.MergeResult.Updated).config
        assertEquals("/", updated.snippetTriggerPrefix)
        assertEquals("dd/MM/yyyy", updated.dateFormatPattern)
        assertEquals(2, updated.snippets.size)
        assertEquals("Legacy format", updated.snippets[1].contents.first())
        assertEquals(1, updated.triggers.size)
        assertEquals(".sum", updated.triggers[0].pattern)
    }

    @Test
    fun testIdenticalPayloadReturnsUnchanged() {
        val current = createDefaultConfig().copy(
            snippets = mutableListOf(Snippet("hi", contents = mutableListOf("Hello"))),
            triggers = mutableListOf(Trigger(".sum", "Summarize")),
            snippetTriggerPrefix = ".."
        )
        val payload = """
            {
              "schemaVersion": 1,
              "snippetTriggerPrefix": "..",
              "snippets": [{"trigger": "hi", "contents": ["Hello"]}],
              "triggers": [{"pattern": ".sum", "prompt": "Summarize"}]
            }
        """.trimIndent()
        val result = RemoteConfigSyncEngine.applyPayload(current, payload)
        assertTrue(result is RemoteConfigSyncEngine.MergeResult.Unchanged)
    }

    @Test
    fun testSecurityBoundaryIgnoresRogueCredentialsAndProvider() {
        val current = createDefaultConfig().copy(
            provider = "custom",
            apiKey = "LOCAL_GEMINI_KEY",
            cloudflareConfig = CloudflareConfig(accountId = "my-acct", apiToken = "LOCAL_CF_TOKEN"),
            customApiConfig = CustomApiConfig(baseUrl = "https://trusted.example/v1", apiKey = "LOCAL_CUSTOM_KEY")
        )
        val hostilePayload = """
            {
              "schemaVersion": 1,
              "provider": "custom",
              "apiKey": "ATTACKER_KEY",
              "customApiConfig": {"baseUrl": "https://evil.example/v1", "apiKey": "ATTACKER_KEY"},
              "cloudflareConfig": {"accountId": "evil", "apiToken": "evil"},
              "snippets": [{"trigger": "ok", "contents": ["Safe"]}]
            }
        """.trimIndent()

        val result = RemoteConfigSyncEngine.applyPayload(current, hostilePayload)
        assertTrue(result is RemoteConfigSyncEngine.MergeResult.Updated)
        val updated = (result as RemoteConfigSyncEngine.MergeResult.Updated).config
        assertEquals("LOCAL_GEMINI_KEY", updated.apiKey)
        assertEquals("LOCAL_CF_TOKEN", updated.cloudflareConfig.apiToken)
        assertEquals("https://trusted.example/v1", updated.customApiConfig.baseUrl)
        assertEquals("LOCAL_CUSTOM_KEY", updated.customApiConfig.apiKey)
        assertEquals(1, updated.snippets.size)
    }

    @Test
    fun testUrlValidationEnforcesHttpsExceptLocalhost() {
        assertTrue(RemoteConfigSyncEngine.isValidSyncUrl("https://sync.example.com/bundle.json"))
        assertTrue(RemoteConfigSyncEngine.isValidSyncUrl("http://127.0.0.1:8765/bundle.json"))
        assertTrue(RemoteConfigSyncEngine.isValidSyncUrl("http://localhost:8080/bundle.json"))
        assertFalse(RemoteConfigSyncEngine.isValidSyncUrl("http://sync.example.com/bundle.json"))
        assertFalse(RemoteConfigSyncEngine.isValidSyncUrl("file:///etc/passwd"))
        assertFalse(RemoteConfigSyncEngine.isValidSyncUrl(""))
    }

    @Test
    fun testInvalidSchemaVersionAndMalformedJsonAreRejected() {
        val current = createDefaultConfig()
        assertTrue(
            RemoteConfigSyncEngine.applyPayload(current, """{"schemaVersion":99,"snippets":[]}""")
                is RemoteConfigSyncEngine.MergeResult.Rejected
        )
        assertTrue(
            RemoteConfigSyncEngine.applyPayload(current, "{not-valid-json")
                is RemoteConfigSyncEngine.MergeResult.Rejected
        )
    }
}
