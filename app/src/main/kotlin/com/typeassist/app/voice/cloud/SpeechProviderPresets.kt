package com.typeassist.app.voice.cloud

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object SpeechProviderPresets {
    const val GEMINI_HOST = "generativelanguage.googleapis.com"
    const val GEMINI_ENDPOINT = "https://$GEMINI_HOST/v1beta/openai/chat/completions"
    const val GEMINI_MODEL = "gemini-3.5-flash-lite"
    const val MISTRAL_ENDPOINT = "https://api.mistral.ai/v1/audio/transcriptions"
    const val MISTRAL_MODEL = "voxtral-mini-transcribe-3-0"

    data class Preset(
        val name: String,
        val endpoint: String,
        val model: String
    )

    data class ModelSuggestion(
        val name: String,
        val id: String
    )

    val openRouterSpeechModels: List<ModelSuggestion> = listOf(
        ModelSuggestion("Whisper Large V3 Turbo", "openai/whisper-large-v3-turbo"),
        ModelSuggestion("Whisper Large V3", "openai/whisper-large-v3"),
        ModelSuggestion("Mistral Voxtral Mini Transcribe", "mistralai/voxtral-mini-transcribe")
    )

    val speechToText: List<Preset> = listOf(
        Preset("Groq", "https://api.groq.com/openai/v1/audio/transcriptions", "whisper-large-v3-turbo"),
        Preset("OpenAI", "https://api.openai.com/v1/audio/transcriptions", "whisper-1"),
        Preset("Mistral", MISTRAL_ENDPOINT, MISTRAL_MODEL),
        Preset("OpenRouter", "https://openrouter.ai/api/v1/audio/transcriptions", openRouterSpeechModels.first().id),
        Preset("Google Gemini", GEMINI_ENDPOINT, GEMINI_MODEL)
    )

    fun isGemini(endpoint: String): Boolean {
        val host = hostOf(endpoint)
        return host.equals(GEMINI_HOST, ignoreCase = true)
    }

    fun isOpenRouter(endpoint: String): Boolean {
        val host = hostOf(endpoint)
        return host.equals("openrouter.ai", ignoreCase = true) ||
            host.endsWith(".openrouter.ai", ignoreCase = true)
    }

    fun isChatCompletions(endpoint: String): Boolean {
        if (isGemini(endpoint)) return true
        val parsed = normalizeEndpoint(endpoint).toHttpUrlOrNull()
        val path = parsed?.encodedPath ?: endpoint.substringBefore('?')
        return path.trimEnd('/').endsWith("/chat/completions", ignoreCase = true)
    }

    fun normalizeEndpoint(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        val parsed = withScheme.toHttpUrlOrNull() ?: return withScheme
        return if (parsed.encodedPath == "/" || parsed.encodedPath.isEmpty()) {
            parsed.newBuilder().encodedPath("/v1/audio/transcriptions").build().toString()
        } else {
            withScheme
        }
    }

    fun hostOf(endpoint: String): String {
        val normalized = normalizeEndpoint(endpoint)
        return normalized.toHttpUrlOrNull()?.host.orEmpty()
    }

    fun redactOrigin(endpoint: String): String {
        val parsed = normalizeEndpoint(endpoint).toHttpUrlOrNull() ?: return endpoint.trim()
        return "${parsed.scheme}://${parsed.host}" +
            if ((parsed.scheme == "http" && parsed.port != 80) || (parsed.scheme == "https" && parsed.port != 443)) {
                ":${parsed.port}"
            } else {
                ""
            }
    }

    fun indexOf(endpoint: String): Int {
        val host = hostOf(endpoint)
        if (host.isEmpty()) return -1
        return speechToText.indexOfFirst { hostOf(it.endpoint).equals(host, ignoreCase = true) }
    }
}
