package com.typeassist.app.sync

import android.content.Context
import com.google.gson.Gson
import com.typeassist.app.data.AppConfig
import com.typeassist.app.data.RemoteSyncConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Conditional HTTP pull client (`If-None-Match` / `304 Not Modified`) for Remote Config Sync.
 */
object RemoteConfigSyncClient {

    private const val PREFS_NAME = "GeminiConfig"
    private const val CONFIG_KEY = "config_json"
    private const val ROLLBACK_KEY = "sync_rollback_config_json"

    data class SyncOutcome(
        val ok: Boolean,
        val message: String,
        val updatedConfig: AppConfig? = null
    )

    fun syncNow(context: Context, baseClient: OkHttpClient): SyncOutcome {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val gson = Gson()
        val rawConfig = prefs.getString(CONFIG_KEY, null)
            ?: return SyncOutcome(false, "No local configuration found")

        val current = try {
            gson.fromJson(rawConfig, AppConfig::class.java)
        } catch (e: Exception) {
            return SyncOutcome(false, "Failed to read local config: ${e.message}")
        } ?: return SyncOutcome(false, "Local config is empty")

        val syncCfg = current.remoteSyncConfig ?: RemoteSyncConfig()
        val url = syncCfg.syncUrl.trim()
        if (!RemoteConfigSyncEngine.isValidSyncUrl(url)) {
            return recordStatus(prefs, gson, current, false, "Invalid sync URL (HTTPS required)")
        }

        val reqBuilder = Request.Builder().url(url).get()
        if (syncCfg.bearerToken.isNotBlank()) {
            reqBuilder.addHeader("Authorization", "Bearer ${syncCfg.bearerToken.trim()}")
        }
        if (syncCfg.lastEtag.isNotBlank()) {
            reqBuilder.addHeader("If-None-Match", syncCfg.lastEtag.trim())
        }

        val client = baseClient.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()

        return try {
            client.newCall(reqBuilder.build()).execute().use { response ->
                when (response.code) {
                    304 -> recordStatus(prefs, gson, current, true, "Up to date (304)")
                    in 200..299 -> {
                        val body = response.body?.string() ?: ""
                        val newEtag = response.header("ETag") ?: syncCfg.lastEtag
                        when (val merge = RemoteConfigSyncEngine.applyPayload(current, body)) {
                            is RemoteConfigSyncEngine.MergeResult.Rejected -> {
                                recordStatus(prefs, gson, current, false, "Rejected: ${merge.reason}")
                            }
                            is RemoteConfigSyncEngine.MergeResult.Unchanged -> {
                                val nextSync = syncCfg.copy(
                                    lastEtag = newEtag,
                                    lastSyncedAtMs = System.currentTimeMillis(),
                                    lastSyncStatus = "Up to date (no changes)"
                                )
                                val updated = current.copy(remoteSyncConfig = nextSync)
                                prefs.edit().putString(CONFIG_KEY, gson.toJson(updated)).apply()
                                SyncOutcome(true, nextSync.lastSyncStatus, updated)
                            }
                            is RemoteConfigSyncEngine.MergeResult.Updated -> {
                                val statusMsg = "Synced ${merge.snippetCount} snippets, ${merge.triggerCount} triggers"
                                val nextSync = syncCfg.copy(
                                    lastEtag = newEtag,
                                    lastSyncedAtMs = System.currentTimeMillis(),
                                    lastSyncStatus = statusMsg
                                )
                                val updated = merge.config.copy(remoteSyncConfig = nextSync)
                                prefs.edit()
                                    .putString(ROLLBACK_KEY, rawConfig)
                                    .putString(CONFIG_KEY, gson.toJson(updated))
                                    .apply()
                                SyncOutcome(true, statusMsg, updated)
                            }
                        }
                    }
                    else -> recordStatus(prefs, gson, current, false, "HTTP ${response.code}")
                }
            }
        } catch (e: Exception) {
            recordStatus(prefs, gson, current, false, "Network error: ${e.message}")
        }
    }

    fun rollbackLastSync(context: Context): AppConfig? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val snapshot = prefs.getString(ROLLBACK_KEY, null) ?: return null
        val restored = try {
            Gson().fromJson(snapshot, AppConfig::class.java)
        } catch (_: Exception) {
            return null
        } ?: return null
        prefs.edit()
            .putString(CONFIG_KEY, snapshot)
            .remove(ROLLBACK_KEY)
            .apply()
        return restored
    }

    private fun recordStatus(
        prefs: android.content.SharedPreferences,
        gson: Gson,
        current: AppConfig,
        ok: Boolean,
        message: String
    ): SyncOutcome {
        val syncCfg = current.remoteSyncConfig ?: RemoteSyncConfig()
        val updated = current.copy(
            remoteSyncConfig = syncCfg.copy(
                lastSyncedAtMs = System.currentTimeMillis(),
                lastSyncStatus = message
            )
        )
        prefs.edit().putString(CONFIG_KEY, gson.toJson(updated)).apply()
        return SyncOutcome(ok, message, updated)
    }
}
