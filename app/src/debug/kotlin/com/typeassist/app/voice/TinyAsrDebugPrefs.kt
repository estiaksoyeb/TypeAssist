package com.typeassist.app.voice

import android.content.Context
import android.content.SharedPreferences

/**
 * Debug-only persistent settings for TinyASR voice typing.
 * Stored in `"TinyAsrDebugPrefs"` so defaults can be tuned without touching production AppConfig.
 */
internal object TinyAsrDebugPrefs {
    const val PREFS_NAME = FloatingVoiceOverlay.PREFS_NAME
    const val KEY_FLOATING_ENABLED = FloatingVoiceOverlay.KEY_FLOATING_ENABLED
    const val KEY_SELECTED_LANGUAGE = "selected_language"
    const val KEY_ACTIVE_MODEL = "active_model_file"
    const val KEY_THREADS = "asr_threads"
    const val KEY_MAX_RECORDING_SEC = "max_recording_sec"
    const val KEY_AI_CLEANUP_ENABLED = "ai_cleanup_enabled"
    const val KEY_AI_CLEANUP_PROMPT = "ai_cleanup_prompt"
    const val KEY_VOICE_HISTORY_ENABLED = "voice_history_enabled"
    const val KEY_TINYPAR_ENABLED = "tinypar_enabled"

    const val DEFAULT_LANGUAGE = "en"
    const val DEFAULT_MODEL_FILE = "en-ru-uk.tzf"
    const val DEFAULT_THREADS = 0 // 0 = auto-detect big cores and pin
    const val DEFAULT_MAX_RECORDING_SEC = 600 // 10 minutes; 0 = unlimited
    const val DEFAULT_AI_CLEANUP_PROMPT =
        "Fix grammar, punctuation, and capitalization of this voice transcript. Return only the cleaned text."

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isFloatingEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_FLOATING_ENABLED, false)

    fun setFloatingEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_FLOATING_ENABLED, enabled).apply()
    }

    fun getSelectedLanguage(context: Context): String =
        prefs(context).getString(KEY_SELECTED_LANGUAGE, DEFAULT_LANGUAGE)
            ?.trim()?.ifEmpty { DEFAULT_LANGUAGE } ?: DEFAULT_LANGUAGE

    fun setSelectedLanguage(context: Context, lang: String) {
        val clean = lang.trim().ifEmpty { DEFAULT_LANGUAGE }
        prefs(context).edit().putString(KEY_SELECTED_LANGUAGE, clean).apply()
    }

    fun getActiveModelFile(context: Context): String =
        prefs(context).getString(KEY_ACTIVE_MODEL, DEFAULT_MODEL_FILE)
            ?.trim()?.ifEmpty { DEFAULT_MODEL_FILE } ?: DEFAULT_MODEL_FILE

    fun setActiveModelFile(context: Context, fileName: String) {
        val clean = fileName.trim().ifEmpty { DEFAULT_MODEL_FILE }
        prefs(context).edit().putString(KEY_ACTIVE_MODEL, clean).apply()
    }

    fun getThreadCount(context: Context): Int =
        prefs(context).getInt(KEY_THREADS, DEFAULT_THREADS).coerceIn(0, 8)

    fun setThreadCount(context: Context, threads: Int) {
        prefs(context).edit().putInt(KEY_THREADS, threads.coerceIn(0, 8)).apply()
    }

    fun getMaxRecordingSeconds(context: Context): Int =
        prefs(context).getInt(KEY_MAX_RECORDING_SEC, DEFAULT_MAX_RECORDING_SEC).coerceAtLeast(0)

    fun setMaxRecordingSeconds(context: Context, seconds: Int) {
        prefs(context).edit().putInt(KEY_MAX_RECORDING_SEC, seconds.coerceAtLeast(0)).apply()
    }

    fun isAiCleanupEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AI_CLEANUP_ENABLED, false)

    fun setAiCleanupEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AI_CLEANUP_ENABLED, enabled).apply()
    }

    fun getAiCleanupPrompt(context: Context): String =
        prefs(context).getString(KEY_AI_CLEANUP_PROMPT, DEFAULT_AI_CLEANUP_PROMPT)
            ?.trim()?.ifEmpty { DEFAULT_AI_CLEANUP_PROMPT } ?: DEFAULT_AI_CLEANUP_PROMPT

    fun setAiCleanupPrompt(context: Context, prompt: String) {
        val clean = prompt.trim().ifEmpty { DEFAULT_AI_CLEANUP_PROMPT }
        prefs(context).edit().putString(KEY_AI_CLEANUP_PROMPT, clean).apply()
    }

    fun isVoiceHistoryEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_VOICE_HISTORY_ENABLED, true)

    fun setVoiceHistoryEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_VOICE_HISTORY_ENABLED, enabled).apply()
    }

    fun isTinyParEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_TINYPAR_ENABLED, false)

    fun setTinyParEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_TINYPAR_ENABLED, enabled).apply()
    }
}
