package com.typeassist.app.voice

internal data class TinyModelPack(
    val fileName: String,
    val displayName: String,
    val languages: List<String>,
    val approxSizeMb: Double
) {
    val downloadUrl: String
        get() = "${TinyCatalog.MODELS_BASE_URL}$fileName.gz"
}

/**
 * Curated catalog of TinyASR int4 language packs and auxiliary models.
 * Mirrors the upstream pack list for the pinned TinyASR revision (API v10).
 */
internal object TinyCatalog {
    const val MODELS_BASE_URL =
        "https://huggingface.co/TelegramMessenger/TinyASR/resolve/main/models/"
    const val TINYPAR_FILE_NAME = "tinypar.tpar"
    const val TINYPAR_URL = "${MODELS_BASE_URL}tinypar.tpar.gz"
    const val TINYPAR_APPROX_MB = 0.8

    val packs: List<TinyModelPack> = listOf(
        TinyModelPack("en-ru-uk.tzf", "English, Russian, Ukrainian", listOf("en", "ru", "uk"), 33.4),
        TinyModelPack("en-es-it-pt.tzf", "Spanish, Italian, Portuguese", listOf("es", "it", "pt"), 32.2),
        TinyModelPack("uz.tzf", "Uzbek", listOf("uz-Latn", "uz-Latin-Russian", "uz-Cyrl"), 34.2),
        TinyModelPack("fa.tzf", "Persian", listOf("fa"), 35.8),
        TinyModelPack("en-km.tzf", "Khmer", listOf("km"), 30.1),
        TinyModelPack(
            "ar.tzf",
            "Arabic (standard + 11 dialects)",
            listOf(
                "ar", "ar-EG", "ar-Levantine", "ar-Gulf", "ar-IQ", "ar-MA",
                "ar-DZ", "ar-TN", "ar-LY", "ar-SD", "ar-YE", "ar-MR"
            ),
            31.3
        ),
        TinyModelPack("id-ms.tzf", "Indonesian, Malay", listOf("id", "ms"), 31.3),
        TinyModelPack("fr-de.tzf", "French, German", listOf("fr", "de"), 32.3),
        TinyModelPack("zh.tzf", "Chinese (Simplified, Traditional)", listOf("zh-Hans", "zh-Hant"), 37.2),
        TinyModelPack("tr-az.tzf", "Turkish, Azerbaijani", listOf("tr", "az"), 31.3),
        TinyModelPack("hi-mr-ur.tzf", "Hindi, Marathi, Urdu", listOf("hi", "hi-Deva", "mr", "mr-Deva", "ur"), 31.8),
        TinyModelPack("pl-cs-sk.tzf", "Polish, Czech, Slovak", listOf("pl", "cs", "sk"), 31.8),
        TinyModelPack(
            "bg-sr-hr-bs-sl-mk.tzf",
            "Bulgarian, Serbian, Croatian, Bosnian, Slovenian, Macedonian",
            listOf("bg", "sr", "sr_latn", "hr", "bs", "sl", "mk"),
            35.8
        ),
        TinyModelPack("ko.tzf", "Korean", listOf("ko"), 36.0),
        TinyModelPack("vi.tzf", "Vietnamese", listOf("vi"), 35.1),
        TinyModelPack(
            "nl-sv-no-da-is-af.tzf",
            "Dutch, Swedish, Norwegian, Danish, Icelandic, Afrikaans",
            listOf("nl", "sv", "no-Bokmål", "no-Nynorsk", "da", "is", "af"),
            36.5
        ),
        TinyModelPack("ja.tzf", "Japanese (Standard, Hiragana, Katakana)", listOf("ja", "ja-Hira", "ja-Kana"), 37.0),
        TinyModelPack("he.tzf", "Hebrew", listOf("he"), 36.1),
        TinyModelPack("kk-ky.tzf", "Kazakh, Kyrgyz", listOf("kk", "ky"), 36.0),
        TinyModelPack("th-lo.tzf", "Thai, Lao", listOf("th", "lo"), 35.1),
        TinyModelPack("my.tzf", "Burmese", listOf("my"), 34.2),
        TinyModelPack(
            "gu-bn-pa-si-or-as.tzf",
            "Gujarati, Bengali, Punjabi, Sinhala, Odia, Assamese",
            listOf("gu", "bn", "pa", "si", "or", "as"),
            36.5
        ),
        TinyModelPack("ta-te-kn-ml.tzf", "Tamil, Telugu, Kannada, Malayalam", listOf("ta", "te", "kn", "ml"), 37.0),
        TinyModelPack("hu-fi-et.tzf", "Hungarian, Finnish, Estonian", listOf("hu", "fi", "et"), 36.2),
        TinyModelPack("ro-sq.tzf", "Romanian, Albanian", listOf("ro", "sq"), 35.1),
        TinyModelPack("el.tzf", "Greek", listOf("el"), 34.2),
        TinyModelPack("ka-hy.tzf", "Georgian, Armenian", listOf("ka", "hy"), 35.1),
        TinyModelPack("yue.tzf", "Cantonese", listOf("yue"), 37.9),
        TinyModelPack("lt-lv.tzf", "Lithuanian, Latvian", listOf("lt", "lv"), 35.1),
        TinyModelPack("ku.tzf", "Kurdish (Kurmanji, Sorani)", listOf("ku-Kurmanji", "ku-Sorani"), 35.1),
        TinyModelPack("tt-ba.tzf", "Tatar, Bashkir", listOf("tt", "ba"), 36.0),
        TinyModelPack("mn.tzf", "Mongolian", listOf("mn"), 35.0),
        TinyModelPack("tg.tzf", "Tajik", listOf("tg"), 35.0),
        TinyModelPack("tk.tzf", "Turkmen", listOf("tk"), 35.0),
        TinyModelPack("am.tzf", "Amharic", listOf("am"), 35.0),
        TinyModelPack("be.tzf", "Belarusian", listOf("be"), 35.1),
        TinyModelPack("bn.tzf", "Bengali", listOf("bn"), 34.2)
    )

    private val byFile = packs.associateBy { it.fileName }

    fun findPack(fileName: String): TinyModelPack? = byFile[fileName]

    fun search(query: String): List<TinyModelPack> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return packs
        return packs.filter { pack ->
            pack.fileName.lowercase().contains(q) ||
                pack.displayName.lowercase().contains(q) ||
                pack.languages.any { it.lowercase().contains(q) }
        }
    }

    fun sanitizeSafeFileName(rawName: String, requiredExt: String = ".tzf"): String? {
        val trimmed = rawName.trim()
        if (trimmed.isEmpty() || trimmed.contains("..")) return null
        val base = trimmed
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .trim()
        if (base.isEmpty() || base == ".") return null
        val cleaned = base.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val strippedGz = if (cleaned.endsWith(".gz", ignoreCase = true)) {
            cleaned.dropLast(3)
        } else {
            cleaned
        }
        if (strippedGz.isEmpty()) return null
        return if (strippedGz.endsWith(requiredExt, ignoreCase = true)) {
            strippedGz
        } else {
            "$strippedGz$requiredExt"
        }
    }
}
