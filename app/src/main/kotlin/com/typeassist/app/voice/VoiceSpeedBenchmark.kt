package com.typeassist.app.voice

import android.content.Context
import androidx.annotation.Keep
import com.google.gson.Gson
import com.typeassist.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Keep
internal data class NativeTranscribeResponse(
    val ok: Boolean = false,
    val loadMs: Double = 0.0,
    val decodeMs: Double = 0.0,
    val transcript: String? = null,
    val error: String? = null
)

@Keep
internal data class NativeLanguagesResponse(
    val ok: Boolean = false,
    val languages: List<String>? = null,
    val error: String? = null
)

internal enum class SpeedRating {
    EXCELLENT,
    FAST,
    FAIR,
    SLOW
}

internal data class VoiceBenchmarkResult(
    val coldLoadMs: Double,
    val decodeMs: Double,
    val audioDurationMs: Long,
    val speedRealtime: Double
) {
    val rating: SpeedRating
        get() = when {
            speedRealtime >= 6.0 -> SpeedRating.EXCELLENT
            speedRealtime >= 3.0 -> SpeedRating.FAST
            speedRealtime >= 1.5 -> SpeedRating.FAIR
            else -> SpeedRating.SLOW
        }
}

/**
 * Benchmarks installed TinyASR packs offline using synthetic 16 kHz mono audio
 * without bundling any .wav assets in the APK.
 */
internal object VoiceSpeedBenchmark {
    private const val PREFS_NAME = "voice_benchmarks"
    private const val PROBE_SECONDS = 8
    private const val SAMPLE_RATE = 16_000
    private val gson = Gson()

    suspend fun run(
        context: Context,
        packId: String,
        language: String,
        threads: Int
    ): Result<VoiceBenchmarkResult> = withContext(Dispatchers.Default) {
        runCatching {
            val vadFile = VoiceModelStore.vadFile(context)
            require(VoiceModelStore.isVadInstalled(context)) {
                context.getString(R.string.voice_err_vad_missing)
            }
            val modelFile = VoiceModelStore.packFile(context, packId)
            require(modelFile.isFile) {
                context.getString(R.string.voice_err_model_missing, packId)
            }

            // Deterministic 8 s low-amplitude test buffer (zero bundled audio assets needed).
            val pcm = FloatArray(PROBE_SECONDS * SAMPLE_RATE) { i ->
                (kotlin.math.sin(i * 0.05) * 0.02).toFloat()
            }
            val paraPath = VoiceModelStore.tinyParFile(context).takeIf { VoiceModelStore.isTinyParInstalled(context) }?.absolutePath
            val asrLang = TinyCatalog.asrLanguageCode(language)

            val rawCold = TinyAsrNative.transcribe(
                modelPath = modelFile.absolutePath,
                vadPath = vadFile.absolutePath,
                paraPath = paraPath,
                lang = asrLang,
                threads = threads,
                pcm = pcm
            )
            val parsedCold = parseResponse(context, rawCold)

            val rawWarm = TinyAsrNative.transcribe(
                modelPath = modelFile.absolutePath,
                vadPath = vadFile.absolutePath,
                paraPath = paraPath,
                lang = asrLang,
                threads = threads,
                pcm = pcm
            )
            val parsedWarm = parseResponse(context, rawWarm)

            val durationMs = PROBE_SECONDS * 1000L
            val effectiveDecodeMs = parsedWarm.decodeMs.coerceAtLeast(1.0)
            val result = VoiceBenchmarkResult(
                coldLoadMs = parsedCold.loadMs,
                decodeMs = effectiveDecodeMs,
                audioDurationMs = durationMs,
                speedRealtime = durationMs / effectiveDecodeMs
            )
            save(context, packId, result)
            result
        }
    }

    fun saved(context: Context, packId: String): VoiceBenchmarkResult? {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(packId, null) ?: return null
        return runCatching { gson.fromJson(raw, VoiceBenchmarkResult::class.java) }.getOrNull()
    }

    fun save(context: Context, packId: String, result: VoiceBenchmarkResult) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(packId, gson.toJson(result))
            .apply()
    }

    fun clear(context: Context, packId: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(packId)
            .apply()
    }

    fun formatSummary(context: Context, result: VoiceBenchmarkResult): String {
        val ratingLabel = when (result.rating) {
            SpeedRating.EXCELLENT -> context.getString(R.string.voice_rating_excellent)
            SpeedRating.FAST -> context.getString(R.string.voice_rating_fast)
            SpeedRating.FAIR -> context.getString(R.string.voice_rating_fair)
            SpeedRating.SLOW -> context.getString(R.string.voice_rating_slow)
        }
        return context.getString(
            R.string.voice_benchmark_summary,
            result.speedRealtime,
            ratingLabel,
            result.coldLoadMs,
            result.decodeMs
        )
    }

    private fun parseResponse(context: Context, rawJson: String): NativeTranscribeResponse {
        val parsed = gson.fromJson(rawJson, NativeTranscribeResponse::class.java)
            ?: error(context.getString(R.string.voice_err_invalid_native_response))
        if (!parsed.ok) error(parsed.error ?: context.getString(R.string.voice_err_benchmark_failed))
        return parsed
    }
}
