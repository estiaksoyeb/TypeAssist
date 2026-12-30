package com.typeassist.app.sync

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.typeassist.app.data.AppConfig
import com.typeassist.app.data.InlineCommand
import com.typeassist.app.data.Snippet
import com.typeassist.app.data.Trigger
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Pure-Kotlin schema validator and safe merger for Remote Config Pull Sync.
 *
 * Security boundary:
 * - Only HTTPS URLs are allowed (plus `http://127.0.0.1` / `http://localhost` for local dev).
 * - Only declarative fields are merged: `snippets`, `triggers`, `inlineCommands`,
 *   `dateFormatPattern`, `timeFormatPattern`, and `snippetTriggerPrefix`.
 * - Sensitive fields (`provider`, `apiKey`, `model`, `customApiConfig`, `cloudflareConfig`,
 *   `localLlmConfig`, `saved*Configs`, `remoteSyncConfig`) can NEVER be altered by remote payloads.
 */
object RemoteConfigSyncEngine {

    const val SUPPORTED_SCHEMA_VERSION = 1
    const val MAX_PAYLOAD_BYTES = 262_144
    const val MAX_SNIPPETS = 500
    const val MAX_TRIGGERS = 100
    const val MAX_INLINE_COMMANDS = 100
    const val MAX_VARIATIONS = 50
    const val MAX_TEXT_LENGTH = 8000

    private val gson: Gson = GsonBuilder().create()

    data class RemoteSyncPayload(
        val schemaVersion: Int? = null,
        val snippets: List<Snippet>? = null,
        val triggers: List<Trigger>? = null,
        val inlineCommands: List<InlineCommand>? = null,
        val dateFormatPattern: String? = null,
        val timeFormatPattern: String? = null,
        val snippetTriggerPrefix: String? = null
    )

    sealed class MergeResult {
        data class Updated(
            val config: AppConfig,
            val snippetCount: Int,
            val triggerCount: Int,
            val contentHash: String
        ) : MergeResult()

        data class Unchanged(val contentHash: String) : MergeResult()
        data class Rejected(val reason: String) : MergeResult()
    }

    fun isValidSyncUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase() ?: return false
            val host = uri.host?.lowercase() ?: return false
            if (host.isBlank()) return false
            when (scheme) {
                "https" -> true
                "http" -> host == "127.0.0.1" || host == "localhost"
                else -> false
            }
        } catch (_: Exception) {
            false
        }
    }

    fun applyPayload(current: AppConfig, payloadJson: String): MergeResult {
        val bytes = payloadJson.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size > MAX_PAYLOAD_BYTES) {
            return MergeResult.Rejected("Payload exceeds ${MAX_PAYLOAD_BYTES} bytes")
        }

        val payload = try {
            gson.fromJson(payloadJson, RemoteSyncPayload::class.java)
        } catch (e: Exception) {
            return MergeResult.Rejected("Malformed JSON payload: ${e.message}")
        } ?: return MergeResult.Rejected("Empty JSON payload")

        if (payload.schemaVersion != SUPPORTED_SCHEMA_VERSION) {
            return MergeResult.Rejected(
                "Unsupported schemaVersion=${payload.schemaVersion} (expected $SUPPORTED_SCHEMA_VERSION)"
            )
        }

        val mergedSnippets = if (payload.snippets != null) {
            if (payload.snippets.size > MAX_SNIPPETS) {
                return MergeResult.Rejected("Too many snippets (max $MAX_SNIPPETS)")
            }
            payload.snippets.mapNotNull { s ->
                val trig = s.trigger.trim()
                if (trig.isEmpty() || trig.length > 32) return@mapNotNull null
                val rawList = buildList {
                    if (s.contents != null) addAll(s.contents)
                    if (!s.content.isNullOrEmpty() && !contains(s.content)) add(s.content)
                }
                val cleanContents = rawList
                    .filter { it.isNotBlank() && it.length <= MAX_TEXT_LENGTH }
                    .take(MAX_VARIATIONS)
                    .toMutableList()
                if (cleanContents.isEmpty()) return@mapNotNull null
                Snippet(trigger = trig, content = "", contents = cleanContents)
            }.toMutableList()
        } else {
            current.snippets
        }

        val mergedTriggers = if (payload.triggers != null) {
            if (payload.triggers.size > MAX_TRIGGERS) {
                return MergeResult.Rejected("Too many triggers (max $MAX_TRIGGERS)")
            }
            payload.triggers.mapNotNull { t ->
                val pat = t.pattern.trim()
                val prompt = t.prompt.trim()
                if (pat.isEmpty() || pat.length > 32 || prompt.isEmpty() || prompt.length > 4000) {
                    return@mapNotNull null
                }
                Trigger(pattern = pat, prompt = prompt)
            }.toMutableList()
        } else {
            current.triggers
        }

        val mergedInline = if (payload.inlineCommands != null) {
            if (payload.inlineCommands.size > MAX_INLINE_COMMANDS) {
                return MergeResult.Rejected("Too many inlineCommands (max $MAX_INLINE_COMMANDS)")
            }
            payload.inlineCommands.mapNotNull { c ->
                val pat = c.pattern.trim()
                val prompt = c.prompt.trim()
                if (!pat.contains("%") || pat.length < 3 || prompt.isEmpty() || prompt.length > 4000) {
                    return@mapNotNull null
                }
                InlineCommand(pattern = pat, prompt = prompt)
            }.toMutableList()
        } else {
            current.inlineCommands
        }

        val mergedDateFmt = payload.dateFormatPattern?.trim()?.takeIf { it.isNotEmpty() && it.length <= 40 }
            ?: current.dateFormatPattern
        val mergedTimeFmt = payload.timeFormatPattern?.trim()?.takeIf { it.isNotEmpty() && it.length <= 40 }
            ?: current.timeFormatPattern
        val mergedPrefix = payload.snippetTriggerPrefix?.take(4) ?: current.snippetTriggerPrefix

        // Explicitly preserve provider, API keys, custom endpoints, saved configs, and sync settings.
        val updated = current.copy(
            snippets = mergedSnippets,
            triggers = mergedTriggers,
            inlineCommands = mergedInline,
            dateFormatPattern = mergedDateFmt,
            timeFormatPattern = mergedTimeFmt,
            snippetTriggerPrefix = mergedPrefix
        )

        val currentHash = canonicalHash(current)
        val updatedHash = canonicalHash(updated)
        return if (currentHash == updatedHash) {
            MergeResult.Unchanged(updatedHash)
        } else {
            MergeResult.Updated(
                config = updated,
                snippetCount = mergedSnippets.size,
                triggerCount = mergedTriggers.size,
                contentHash = updatedHash
            )
        }
    }

    private fun canonicalHash(cfg: AppConfig): String {
        val canonical = mapOf(
            "snippets" to cfg.snippets.map { mapOf("trigger" to it.trigger, "contents" to it.contents) },
            "triggers" to cfg.triggers.map { mapOf("pattern" to it.pattern, "prompt" to it.prompt) },
            "inlineCommands" to cfg.inlineCommands.map { mapOf("pattern" to it.pattern, "prompt" to it.prompt) },
            "dateFormatPattern" to cfg.dateFormatPattern,
            "timeFormatPattern" to cfg.timeFormatPattern,
            "snippetTriggerPrefix" to cfg.snippetTriggerPrefix
        )
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(gson.toJson(canonical).toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
