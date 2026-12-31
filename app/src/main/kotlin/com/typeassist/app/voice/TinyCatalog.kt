package com.typeassist.app.voice

internal data class TinyModelPack(
    val id: String,
    val fileName: String,
    val compressedFileName: String,
    val title: String,
    val languages: List<String>,
    val compressedBytes: Long,
    val expandedBytes: Int,
    val gzSha256: String
) {
    val downloadUrl: String
        get() = "${TinyCatalog.SOURCE}/$compressedFileName"

    val approxSizeMb: Double
        get() = compressedBytes / 1_000_000.0
}

/**
 * Full 38-pack Telegram TinyASR catalog with pinned HuggingFace digests,
 * compressed/uncompressed byte contracts, and shared auxiliary models.
 */
internal object TinyCatalog {
    const val SOURCE =
        "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models"

    const val VAD_FILE_NAME = "silero_vad.onnx"
    const val VAD_URL = "$SOURCE/silero_vad.onnx.gz"
    const val VAD_EXPANDED_BYTES = 2_204_103L
    const val VAD_EXPANDED_SHA256 =
        "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"
    val VAD_ALLOWED_IMPORT_SHA256S = setOf(
        VAD_EXPANDED_SHA256,
        // Also allow Silero VAD v5 (snakers4/silero-vad) for manual user imports.
        "1a153a22f4509e292a94e67d6f9b85e8deb25b4988682b7e174c65279d8788e3"
    )

    const val TINYPAR_FILE_NAME = "tinypar.tpar"
    const val TINYPAR_URL = "$SOURCE/tinypar.tpar.gz"
    const val TINYPAR_EXPANDED_BYTES = 809_036L
    const val TINYPAR_EXPANDED_SHA256 =
        "0a1d94dd4580a67ba3a38946ff66681e2640bf02e411604410a12b6103896ac9"

    private fun pack(
        name: String,
        compressedBytes: Long,
        expandedBytes: Int,
        gzSha256: String,
        vararg codes: String
    ): TinyModelPack {
        val list = codes.toList()
        val label = list.map { it.substringBefore('-').uppercase() }.distinct().let { unique ->
            if (unique.size <= 3) unique.joinToString(" / ")
            else "${unique[0]} / ${unique[1]} +${unique.size - 2}"
        }
        return TinyModelPack(
            id = name,
            fileName = "$name.tzf",
            compressedFileName = "$name.tzf.gz",
            title = if (name == "en-ru-uk") "TinyASR · EN / RU / UK" else "TinyASR · $label",
            languages = list,
            compressedBytes = compressedBytes,
            expandedBytes = expandedBytes,
            gzSha256 = gzSha256
        )
    }

    val packs: List<TinyModelPack> = listOf(
        pack("en-ru-uk", 33_400_935L, 38_257_705,
            "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53", "en", "ru", "uk"),
        pack("en-es-it-pt", 32_201_841L, 36_923_569,
            "7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20", "es", "it", "pt", "en"),
        pack("fr-de", 32_274_593L, 37_013_290,
            "bad824503ae2250abab9004e36e863746e540209e01200a2294314e185a6b226", "fr", "de"),
        pack("pl-cs-sk", 31_813_763L, 39_697_123,
            "66ecf9a7b787e9dc77e8b1eb56357e38f309101ea8c531825b34961f8da891fd", "pl", "cs", "sk"),
        pack("hu-fi-et", 37_774_766L, 42_240_304,
            "1a9748a89206e1dd0d34111d36e9c26e6ce81118da9258287601adcaaebca353", "fi", "hu", "et"),
        pack("tr-az", 31_313_496L, 37_020_527,
            "8c24de3262e4615cb0734a32be7ebf9e48eaddf60d9a9bfd4f95d16bb0691a78", "tr", "az"),
        pack("el", 35_845_004L, 40_113_843,
            "d3f8672c1908d2bcc34c92ee33b32ea89deea0c0e94559b923d5b4a7f3cc2361", "el"),
        pack("be", 36_771_925L, 41_182_431,
            "550c75a2e67f7d9a8f9a294a30d174ea3d4e6823035ce7905581f034c406f744", "be"),
        pack("hi-mr-ur", 31_845_582L, 42_916_681,
            "e3e961db0dfb0fc7508b70015280a1e7aae97d5a458840ca08b7d475e59a94ed", "hi", "mr", "ur"),
        pack("ja", 38_764_152L, 43_302_166,
            "a45ae9ceefd835f445129186d305162ee40a2c7603b2c8bd762e4a51cbb303d7", "ja"),
        pack("ko", 37_771_646L, 42_241_406,
            "90628502ceb88b0d06f7d47a0d01f2a2c5be7ff5df940050c8a58837396a24f0", "ko"),
        pack("zh", 37_248_428L, 49_852_403,
            "533cd1ccf30fc6f4e0308dfa81f80f0323bacc51a927c1850a24e7a8e176bb59", "zh", "zh-Hant"),
        pack("ar", 31_288_180L, 47_732_701,
            "ab77dcb6a17fd2b4b0d0ecf1534f6b1147ab28dbabcd6e5a4c4340bdd5eeb4e3", "ar"),
        pack("en-fa", 30_111_631L, 34_619_127,
            "026ec5da9f9eede7619f2c18e1fe2766a389dd6368f998572d2edc7cb9e36411", "fa", "en"),
        pack("am", 36_730_123L, 41_182_851,
            "51a75b6df8bdc1b1d220015c5a9849499dfe63b8e1c59b7e9d4fa5777f6bb827", "am"),
        pack("bg-sr-hr-bs-sl-mk", 36_792_910L, 41_178_617,
            "5a0818f88129b4ca15a6e5684901329a056661d9b8b8025d69ac8bb242d9d189", "bg", "sr", "sr-Latn", "hr", "bs", "sl", "mk"),
        pack("bn", 35_834_382L, 40_115_488,
            "acf676cdf33b97072f83224a5af7af105f1a4d86d7e448b6a4afc5d387cba791", "bn"),
        pack("en-km", 30_127_841L, 34_618_350,
            "3c967ecf85208ef859f8610084df306b844f01a82f072aeda1413f960774d590", "km", "en"),
        pack("fa", 35_815_690L, 40_114_515,
            "88dce8f9af55e337f325834222808017fe5764a35e5a8ac52375b4779808e71f", "fa"),
        pack("gu-bn-pa-si-or-as", 38_290_793L, 42_788_832,
            "5199fb8981ed019731d7baa1b078043607814b9c10ee76f0ef741a4583d9c83d", "gu", "bn", "pa", "si", "or", "as"),
        pack("he", 37_799_563L, 42_249_722,
            "dcda824d137c690816796803af6dfccaab82beb3a1d9387e446803b12aa2d365", "he"),
        pack("id-ms", 31_307_736L, 37_020_915,
            "5f4dc3a9a59b4ffbac3dfcef3cbd487c1859cb3967f38c1400e7a85230ae7eac", "id", "ms"),
        pack("ka-hy", 36_813_389L, 41_183_471,
            "28977ea8f4dae34968e1bc8f717dc8c34773fdbad97e5991c4fa369e22e5d73b", "ka", "hy"),
        pack("kk-ky", 37_766_858L, 42_249_763,
            "9af0bc3bb49824d7c5e02a9f81118b19d5d8984af75479a8ab18e8e0ccc7bd12", "kk", "ky"),
        pack("ku", 36_787_158L, 41_178_347,
            "142e1985f19571e75761fecd7d40d27d67f6c21090e4245cdebbb28205b08ae8", "ku", "ckb"),
        pack("lt-lv", 36_807_639L, 41_175_992,
            "908d833e27a77289c20ff114b9567e45836d33eb7b79af037df649906b7d6991", "lt", "lv"),
        pack("mn", 36_715_471L, 41_184_009,
            "4ad0c074a4996f2e7de27a96504b5967fb53dc218b1c701c7c7b34d87f50f295", "mn"),
        pack("my", 35_838_550L, 40_117_529,
            "d0deec7b8c745e5f66424c3b98e745d300b0c5f881372a040216dfcbdffda7ce", "my"),
        pack("nl-sv-no-da-is-af", 38_278_216L, 42_774_575,
            "f3953e13b986071c11fc333ae6d9ca973fc0a67e9364fb5203e4ac7082e8d234", "nl", "sv", "nb", "nn", "da", "is", "af"),
        pack("ro-sq", 36_809_390L, 41_175_750,
            "3ded1e7a2330cf38ebabbf1521d90f91ab6f3c32fbf01be009910fc190546d91", "ro", "sq"),
        pack("ta-te-kn-ml", 38_749_394L, 43_324_246,
            "650a602c38c3472f0edc7aed79419fa059dc1b8887dc2e49e2333503add04853", "ta", "te", "kn", "ml"),
        pack("tg", 36_742_394L, 41_182_427,
            "362f72d70df36b7c7dfeb78b440165d2c3035468dcb39eed0997aa371ebe2f69", "tg"),
        pack("th-lo", 36_804_870L, 41_183_271,
            "0293cfe94a3a344c308365e348570427d6436f7bcc737da961d69eedc4c2b7d8", "th", "lo"),
        pack("tk", 36_778_359L, 41_178_490,
            "17c8a03f92f6a80f3d20536fea81b685b8fe801f7b2226c767cf0f27fb27c967", "tk"),
        pack("tt-ba", 37_754_681L, 42_248_672,
            "3417ec872ce7cd9fff0935534a01d788d05b66d5c3e1b6c84f2b46d020442052", "tt", "ba"),
        pack("uz", 34_192_838L, 39_151_265,
            "28593eb4d94907077162a508c3953913e25ee1ae7e1c49888812e86e4a955546", "uz", "uz-Cyrl"),
        pack("vi", 36_794_068L, 41_179_177,
            "57435cb0ccc03aabd571b15fe550dcb5474f7abc75d4e7f541aaa7d5cf6d25fe", "vi"),
        pack("yue", 39_728_127L, 44_359_429,
            "8e7cce5aed5c546930259bb7f0eb5073b72194c2a403775b5b30e00c32fec29e", "yue")
    )

    private val byId = packs.associateBy { it.id }

    fun findPack(idOrFile: String): TinyModelPack? {
        val clean = idOrFile.removeSuffix(".gz").removeSuffix(".tzf")
        return byId[clean]
    }

    fun search(query: String): List<TinyModelPack> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return packs
        return packs.filter { pack ->
            pack.id.lowercase().contains(q) ||
                pack.title.lowercase().contains(q) ||
                pack.languages.any { it.lowercase().contains(q) || LanguagePlan.displayName(it).lowercase().contains(q) }
        }
    }

    /** Maps UI language codes to the exact code inside TinyASR model tables. */
    fun asrLanguageCode(uiCode: String): String = when (uiCode) {
        "zh" -> "zh-Hans"
        "uz" -> "uz-Latn"
        "ku" -> "ku-Kurmanji"
        "ckb" -> "ku-Sorani"
        "nb" -> "no-Bokmål"
        "nn" -> "no-Nynorsk"
        else -> uiCode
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
