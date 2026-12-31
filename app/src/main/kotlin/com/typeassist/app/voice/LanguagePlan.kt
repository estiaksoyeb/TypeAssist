package com.typeassist.app.voice

import android.content.Context
import com.typeassist.app.R
import com.typeassist.app.data.VoiceConfig
import java.util.Locale

internal object LanguagePlan {
    private val commonOrder = listOf(
        "en", "es", "fr", "de", "it", "pt", "ru", "uk", "pl", "nl", "tr", "ar",
        "hi", "bn", "ur", "ja", "ko", "zh", "zh-Hant", "vi", "id", "ms", "fa", "he"
    )

    val allCodes: List<String> by lazy {
        val catalogCodes = TinyCatalog.packs.flatMap { it.languages }.toMutableSet()
        val ordered = mutableListOf<String>()
        for (code in commonOrder) {
            if (catalogCodes.remove(code)) ordered.add(code)
        }
        ordered.addAll(catalogCodes.sorted())
        ordered
    }

    fun packsForLanguage(code: String): List<TinyModelPack> {
        val packs = TinyCatalog.packs.filter { code in it.languages }
        return if (code == "en") {
            // Put en-ru-uk first for English because the multi-lang packs order es/fa/km first.
            packs.sortedBy { if (it.id == "en-ru-uk") 0 else 1 }
        } else {
            packs
        }
    }

    fun suggestPack(
        code: String,
        installedIds: Set<String>,
        partialIds: Set<String>
    ): TinyModelPack? {
        val candidates = packsForLanguage(code)
        return candidates.firstOrNull { it.id in installedIds }
            ?: candidates.firstOrNull { it.id in partialIds }
            ?: candidates.firstOrNull()
    }

    fun resolveLanguageForPack(preferredCode: String, packLanguages: List<String>): String {
        if (preferredCode in packLanguages) return preferredCode
        val mapped = TinyCatalog.asrLanguageCode(preferredCode)
        if (mapped in packLanguages) return mapped
        return packLanguages.firstOrNull() ?: "en"
    }

    fun displayName(context: Context, code: String): String = when (code) {
        "zh" -> context.getString(R.string.voice_lang_zh_hans)
        "zh-Hant" -> context.getString(R.string.voice_lang_zh_hant)
        "sr-Latn" -> context.getString(R.string.voice_lang_sr_latn)
        "uz" -> context.getString(R.string.voice_lang_uz_latn)
        "uz-Cyrl" -> context.getString(R.string.voice_lang_uz_cyrl)
        "ku" -> context.getString(R.string.voice_lang_ku_kurmanji)
        "ckb" -> context.getString(R.string.voice_lang_ku_sorani)
        "nb" -> context.getString(R.string.voice_lang_nb)
        "nn" -> context.getString(R.string.voice_lang_nn)
        else -> Locale.forLanguageTag(code).getDisplayName(Locale.ENGLISH)
            .takeIf { it.isNotBlank() && !it.equals(code, ignoreCase = true) }
            ?: code.uppercase()
    }

    fun displayName(code: String): String = when (code) {
        "zh" -> "Chinese (Simplified)"
        "zh-Hant" -> "Chinese (Traditional)"
        "sr-Latn" -> "Serbian (Latin)"
        "uz" -> "Uzbek (Latin)"
        "uz-Cyrl" -> "Uzbek (Cyrillic)"
        "ku" -> "Kurdish (Kurmanji)"
        "ckb" -> "Kurdish (Sorani)"
        "nb" -> "Norwegian (Bokmål)"
        "nn" -> "Norwegian (Nynorsk)"
        else -> Locale.forLanguageTag(code).getDisplayName(Locale.ENGLISH)
            .takeIf { it.isNotBlank() && !it.equals(code, ignoreCase = true) }
            ?: code.uppercase()
    }

    /** Short uppercase pill badge label (e.g. EN, BN, FR). */
    fun shortLabel(code: String): String {
        val clean = code.trim()
        if (clean.isEmpty()) return "EN"
        return when (clean.lowercase()) {
            "zh-hant" -> "ZHT"
            "sr-latn" -> "SRL"
            "uz-cyrl" -> "UZC"
            else -> clean.substringBefore('-').uppercase()
        }
    }
}

/**
 * Pure helpers governing the optional floating-pill quick language switcher.
 * Button appears only when the user selects 2 or more quick languages.
 */
internal object VoiceLanguageSwitcher {
    fun effectiveQuickLanguages(config: VoiceConfig): List<String> =
        config.quickLanguages
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()

    fun floatingPillLabel(config: VoiceConfig): String? {
        val quick = effectiveQuickLanguages(config)
        if (quick.size < 2) return null
        val current = config.language.trim()
        val matched = quick.firstOrNull { it.equals(current, ignoreCase = true) } ?: quick.first()
        return LanguagePlan.shortLabel(matched)
    }

    fun nextLanguage(current: String, quickLanguages: List<String>): String? {
        val clean = quickLanguages.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
        if (clean.size < 2) return null
        val idx = clean.indexOfFirst { it.equals(current.trim(), ignoreCase = true) }
        return if (idx < 0) clean.first() else clean[(idx + 1) % clean.size]
    }

    fun supportsLanguage(packLanguages: List<String>, targetUiCode: String): Boolean {
        val asrCode = TinyCatalog.asrLanguageCode(targetUiCode)
        return packLanguages.any {
            it.equals(targetUiCode, ignoreCase = true) || it.equals(asrCode, ignoreCase = true)
        }
    }

    fun resolveModelIdForLanguage(
        targetUiCode: String,
        currentModelId: String,
        installed: List<InstalledVoiceModel>
    ): String? {
        val current = installed.firstOrNull { it.id == currentModelId }
        if (current != null && supportsLanguage(current.languages, targetUiCode)) {
            return current.id
        }
        return installed.firstOrNull { supportsLanguage(it.languages, targetUiCode) }?.id
    }
}
