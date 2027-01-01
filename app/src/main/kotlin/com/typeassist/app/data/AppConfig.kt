package com.typeassist.app.data

import java.io.Serializable

data class AppConfig(
    var isAppEnabled: Boolean = false,
    var provider: String = "gemini", // "gemini", "cloudflare", "custom", "local"
    var apiKey: String = "",
    var model: String = "gemini-3.5-flash-lite",
    var cloudflareConfig: CloudflareConfig = CloudflareConfig(),
    var customApiConfig: CustomApiConfig = CustomApiConfig(),
    var localLlmConfig: LocalLlmConfig = LocalLlmConfig(),
    var savedLocalModels: MutableList<String> = mutableListOf(),
    var savedCustomConfigs: MutableList<CustomApiConfig> = mutableListOf(),
    var savedGeminiConfigs: MutableList<SavedGeminiConfig> = mutableListOf(),
    var savedCloudflareConfigs: MutableList<CloudflareConfig> = mutableListOf(),
    var triggerDebounceMs: Long = 400L,
    var generationConfig: GenConfig = GenConfig(),
    var triggers: MutableList<Trigger> = mutableListOf(),
    var inlineCommands: MutableList<InlineCommand> = mutableListOf(),
    var snippets: MutableList<Snippet> = mutableListOf(),
    var undoCommandPattern: String = ".undo",
    var snippetTriggerPrefix: String = "ta#",
    var dateFormatPattern: String = "EEEE, MMM d",
    var timeFormatPattern: String = "yyyy-MM-dd HH:mm",
    var saveSnippetPattern: String = "(.save:%:%)",
    var globalTriggerPattern: String = "...%...",
    var isHistoryEnabled: Boolean = true,
    var enableUndoOverlay: Boolean = true,
    var enableLoadingOverlay: Boolean = true,
    var enablePreviewDialog: Boolean = false,
    var allowTriggerAnywhere: Boolean = false,
    var ignorePrecedingWhitespace: Boolean = false,
    var apiTimeoutSeconds: Long = 30L,
    var voiceConfig: VoiceConfig = VoiceConfig()
) : Serializable {
    /** Floating voice overlay and accessibility voice capture are only active when Master Switch is on. */
    fun isVoiceOverlayActive(): Boolean = isAppEnabled && voiceConfig.enabled
}

const val VOICE_MODE_ON_DEVICE = "on_device"
const val VOICE_MODE_SERVER = "server"
const val DEFAULT_VOICE_CLEANUP_PROMPT =
    "Fix grammar, punctuation, and capitalization of this voice transcript. Return only the cleaned text."

data class SpeechServerProfile(
    var id: String = "default",
    var name: String = "Default Server",
    var endpoint: String = "https://api.openai.com/v1/audio/transcriptions",
    var apiKey: String = "",
    var model: String = "whisper-1",
    var noApiKeyNeeded: Boolean = false,
    var languages: String = "en",
    var prompt: String = "",
    var backupProfileId: String? = null
) : Serializable {
    fun isConfigured(): Boolean =
        endpoint.isNotBlank() && (noApiKeyNeeded || apiKey.isNotBlank())
}

data class VoiceConfig(
    var enabled: Boolean = false,
    var engineMode: String = VOICE_MODE_ON_DEVICE,
    var selectedModelId: String = "",
    var language: String = "en",
    var quickLanguages: MutableList<String> = mutableListOf(),
    var threads: Int = 0,
    var tinyParEnabled: Boolean = false,
    var maxRecordingSeconds: Int = 600,
    var swipeDismissMinutes: Int = 10,
    var showOnFieldFocus: Boolean? = true,
    var showOnKeyboardVisible: Boolean? = true,
    var showLiveButton: Boolean? = true,
    var saveToHistoryAndUndo: Boolean = false,
    var aiCleanupEnabled: Boolean = false,
    var aiCleanupPrompt: String = DEFAULT_VOICE_CLEANUP_PROMPT,
    var activeSpeechProfileId: String = "default",
    var speechProfiles: MutableList<SpeechServerProfile> = mutableListOf(SpeechServerProfile())
) : Serializable {
    fun isShowOnFieldFocusEnabled(): Boolean = showOnFieldFocus != false

    fun isShowOnKeyboardVisibleEnabled(): Boolean = showOnKeyboardVisible != false

    fun isLiveButtonEnabled(): Boolean = showLiveButton != false

    fun activeSpeechProfile(): SpeechServerProfile {
        val list = speechProfiles
        return list.firstOrNull { it.id == activeSpeechProfileId } ?: list.firstOrNull() ?: SpeechServerProfile()
    }

    fun backupSpeechProfile(): SpeechServerProfile? {
        val active = activeSpeechProfile()
        val backupId = active.backupProfileId ?: return null
        if (backupId == active.id) return null
        return speechProfiles.firstOrNull { it.id == backupId && it.isConfigured() }
    }
}

/** Fills any null fields left by Gson when deserializing pre-voice AppConfig JSON. */
fun normalizeAppConfig(config: AppConfig): AppConfig {
    if (config.savedCustomConfigs == null) config.savedCustomConfigs = mutableListOf()
    if (config.savedGeminiConfigs == null) config.savedGeminiConfigs = mutableListOf()
    if (config.savedCloudflareConfigs == null) config.savedCloudflareConfigs = mutableListOf()
    if (config.savedLocalModels == null) config.savedLocalModels = mutableListOf()
    if (config.snippets == null) config.snippets = mutableListOf()
    config.snippets.forEach { snippet ->
        if (snippet.contents == null) snippet.contents = mutableListOf()
        if (!snippet.content.isNullOrEmpty()) {
            if (!snippet.contents.contains(snippet.content)) {
                snippet.contents.add(snippet.content)
            }
            snippet.content = ""
        }
    }
    if (config.voiceConfig == null) {
        config.voiceConfig = VoiceConfig()
    } else {
        val vc = config.voiceConfig
        if (vc.engineMode != VOICE_MODE_ON_DEVICE && vc.engineMode != VOICE_MODE_SERVER) {
            vc.engineMode = VOICE_MODE_ON_DEVICE
        }
        if (vc.selectedModelId == null) vc.selectedModelId = ""
        if (vc.language == null) vc.language = "en"
        if (vc.swipeDismissMinutes <= 0) vc.swipeDismissMinutes = 10
        if (vc.showOnFieldFocus == null) vc.showOnFieldFocus = true
        if (vc.showOnKeyboardVisible == null) vc.showOnKeyboardVisible = true
        if (vc.showLiveButton == null) vc.showLiveButton = true
        if (vc.quickLanguages == null) vc.quickLanguages = mutableListOf()
        vc.quickLanguages = vc.quickLanguages
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toMutableList()
        if (vc.aiCleanupPrompt.isNullOrBlank()) vc.aiCleanupPrompt = DEFAULT_VOICE_CLEANUP_PROMPT
        if (vc.speechProfiles == null || vc.speechProfiles.isEmpty()) {
            vc.speechProfiles = mutableListOf(SpeechServerProfile())
        }
        if (vc.activeSpeechProfileId.isNullOrBlank() ||
            vc.speechProfiles.none { it.id == vc.activeSpeechProfileId }
        ) {
            vc.activeSpeechProfileId = vc.speechProfiles.first().id
        }
    }
    return config
}

data class CloudflareConfig(
    var accountId: String = "",
    var apiToken: String = "",
    var model: String = "@cf/meta/llama-3-8b-instruct"
) : Serializable

data class SavedGeminiConfig(
    var apiKey: String = "",
    var model: String = ""
) : Serializable

data class CustomApiConfig(
    var baseUrl: String = "https://api.openai.com/v1",
    var apiKey: String = "",
    var model: String = "gpt-3.5-turbo"
) : Serializable

data class LocalLlmConfig(
    var modelPath: String = "",
    var temperature: Float = 0.7f,
    var topP: Float = 0.9f,
    var maxTokens: Int = 128,
    var numThreads: Int = 4,
    var useGpu: Boolean = false,
    var disableReasoning: Boolean = false
) : Serializable

/** Returns true if the model filename suggests it is a reasoning/thinking model. */
fun isReasoningModel(modelPath: String): Boolean {
    val name = modelPath.substringAfterLast("/").lowercase()
    return listOf(
        "qwq", "qwen3", "deepseek-r", "-r1", "-r2",
        "thinking", "reasoning", "reflect", "magistral", "phi-4-reasoning"
    ).any { name.contains(it) }
}

data class GenConfig(
    var temperature: Double = 0.2,
    var topP: Double = 0.95
) : Serializable

data class Trigger(
    var pattern: String,
    var prompt: String
) : Serializable

data class InlineCommand(
    var pattern: String,
    var prompt: String
) : Serializable

data class Snippet(
    var trigger: String,
    var content: String = "", // For migration
    var contents: MutableList<String> = mutableListOf()
) : Serializable

fun createDefaultConfig(): AppConfig {
    return AppConfig(
        isAppEnabled = false,
        provider = "gemini",
        apiKey = "", 
        model = "gemini-3.5-flash-lite",
        cloudflareConfig = CloudflareConfig(),
        customApiConfig = CustomApiConfig(),
        localLlmConfig = LocalLlmConfig(),
        savedLocalModels = mutableListOf(),
        savedCustomConfigs = mutableListOf(),
        savedGeminiConfigs = mutableListOf(),
        savedCloudflareConfigs = mutableListOf(),
        triggerDebounceMs = 400L,
        generationConfig = GenConfig(temperature = 0.2, topP = 0.95),
        triggers = mutableListOf(
            Trigger(".ta", "Give only the most relevant and complete answer to the query. Do not explain, do not add introductions, disclaimers, or extra text. Output only the answer."),
            Trigger(".g", "Fix grammar, spelling, and punctuation. Return only the corrected text."),
            Trigger(".polite", "Rewrite the text in a polite and professional tone. Return only the rewritten text."),
            Trigger(".casual", "Rewrite in a casual, friendly tone. Return only the rewritten text."),
            Trigger(".improve", "Improve the writing quality and clarity. Return only the improved text."),
            Trigger(".tr", "Translate to English. Return only the translated text.")
        ),
        inlineCommands = mutableListOf(
            InlineCommand("(%:.ta)", "Give only the most relevant and complete answer to the query. Do not explain, do not add introductions, disclaimers, or extra text. Output only the answer."),
            InlineCommand("(%:.g)", "Fix grammar, spelling, and punctuation. Return only the corrected text."),
            InlineCommand("(%:.polite)", "Rewrite the text in a polite and professional tone. Return only the rewritten text.")
        ),
        snippets = mutableListOf(
            Snippet("email", contents = mutableListOf("user@example.com")),
            Snippet("sign", contents = mutableListOf("Best regards,\nUser"))
        ),
        undoCommandPattern = ".undo",
        snippetTriggerPrefix = "..",
        dateFormatPattern = "EEEE, MMM d",
        timeFormatPattern = "yyyy-MM-dd HH:mm",
        saveSnippetPattern = "(.save:%:%)",
        globalTriggerPattern = "...%...",
        isHistoryEnabled = true,
        enableUndoOverlay = true,
        enableLoadingOverlay = true,
        enablePreviewDialog = false,
        allowTriggerAnywhere = false,
        ignorePrecedingWhitespace = false,
        apiTimeoutSeconds = 30L,
        voiceConfig = VoiceConfig()
    )
}
