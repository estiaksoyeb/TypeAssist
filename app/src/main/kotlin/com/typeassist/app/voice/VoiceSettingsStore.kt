package com.typeassist.app.voice

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.GsonBuilder
import com.typeassist.app.data.AppConfig
import com.typeassist.app.data.VoiceConfig
import com.typeassist.app.data.createDefaultConfig
import com.typeassist.app.data.normalizeAppConfig

internal object VoiceSettingsStore {
    const val PREFS_NAME = "GeminiConfig"
    const val KEY_CONFIG_JSON = "config_json"

    private val gson = GsonBuilder().setPrettyPrinting().create()

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadAppConfig(context: Context): AppConfig {
        val raw = prefs(context).getString(KEY_CONFIG_JSON, null) ?: return createDefaultConfig()
        return runCatching {
            val parsed = gson.fromJson(raw, AppConfig::class.java) ?: createDefaultConfig()
            normalizeAppConfig(parsed)
        }.getOrElse { createDefaultConfig() }
    }

    fun loadVoiceConfig(context: Context): VoiceConfig = loadAppConfig(context).voiceConfig

    fun saveVoiceConfig(context: Context, voiceConfig: VoiceConfig) {
        val cfg = loadAppConfig(context)
        cfg.voiceConfig = voiceConfig
        prefs(context).edit().putString(KEY_CONFIG_JSON, gson.toJson(cfg)).apply()
    }
}
