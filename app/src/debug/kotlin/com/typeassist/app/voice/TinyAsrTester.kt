package com.typeassist.app.voice

import android.content.Context
import com.google.gson.Gson
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal data class TinyAsrRunResult(
    val transcript: String,
    val modelLoadMs: Double,
    val decodeMs: Double,
    val audioDurationSec: Double
)

private data class NativeTranscribeResponse(
    val ok: Boolean = false,
    val loadMs: Double = 0.0,
    val decodeMs: Double = 0.0,
    val transcript: String? = null,
    val error: String? = null
)

private data class NativeLanguagesResponse(
    val ok: Boolean = false,
    val languages: List<String>? = null,
    val error: String? = null
)

internal object TinyAsrTester {
    private const val ASSET_MODEL = "en-ru-uk.tzf"
    private const val ASSET_VAD = "silero_vad.onnx"
    private const val ASSET_WAV = "sample_en.wav"
    const val SAMPLE_RATE_HZ = 16_000

    private val mutex = Mutex()
    private val gson = Gson()

    fun ensureModelAndVadFiles(context: Context): Pair<File, File> {
        val dir = File(context.filesDir, "tinyasr_test").apply { mkdirs() }
        val modelFile = ensureAssetCopied(context, ASSET_MODEL, File(dir, ASSET_MODEL))
        val vadFile = ensureAssetCopied(context, ASSET_VAD, File(dir, ASSET_VAD))
        return modelFile to vadFile
    }

    fun readSampleWavPcm(context: Context): FloatArray {
        val dir = File(context.filesDir, "tinyasr_test").apply { mkdirs() }
        val wavFile = ensureAssetCopied(context, ASSET_WAV, File(dir, ASSET_WAV))
        return readMono16kPcm16Wav(wavFile)
    }

    suspend fun transcribeSample(
        context: Context,
        language: String = TinyAsrDebugPrefs.getSelectedLanguage(context),
        threads: Int = TinyAsrDebugPrefs.getThreadCount(context),
        paraPath: String? = null
    ): Result<TinyAsrRunResult> = mutex.withLock {
        runCatching {
            val (modelFile, vadFile) = ensureModelAndVadFiles(context)
            val pcm = readSampleWavPcm(context)
            val audioDurationSec = pcm.size.toDouble() / SAMPLE_RATE_HZ

            val rawJson = TinyAsrNative.transcribe(
                modelPath = modelFile.absolutePath,
                vadPath = vadFile.absolutePath,
                paraPath = paraPath,
                lang = language,
                threads = threads,
                pcm = pcm
            )
            parseTranscribeResult(rawJson, audioDurationSec)
        }
    }

    fun probeModelLanguages(modelFile: File, vadFile: File): Result<List<String>> {
        return runCatching {
            val rawJson = TinyAsrNative.getModelLanguages(
                modelFile.absolutePath,
                vadFile.absolutePath
            )
            val parsed = gson.fromJson(rawJson, NativeLanguagesResponse::class.java)
                ?: error("Failed to parse native languages response: $rawJson")
            if (!parsed.ok) {
                error(parsed.error ?: "Unknown native language query error")
            }
            parsed.languages.orEmpty().filter { it.isNotBlank() }
        }
    }

    fun parseTranscribeResult(rawJson: String, audioDurationSec: Double): TinyAsrRunResult {
        val parsed = gson.fromJson(rawJson, NativeTranscribeResponse::class.java)
            ?: error("Failed to parse native response: $rawJson")

        if (!parsed.ok) {
            error(parsed.error ?: "Unknown native transcription error")
        }

        return TinyAsrRunResult(
            transcript = parsed.transcript.orEmpty(),
            modelLoadMs = parsed.loadMs,
            decodeMs = parsed.decodeMs,
            audioDurationSec = audioDurationSec
        )
    }

    private fun ensureAssetCopied(context: Context, assetName: String, dest: File): File {
        if (dest.exists() && dest.length() > 0L) {
            return dest
        }
        val tmp = File(dest.parentFile, "${dest.name}.tmp")
        if (tmp.exists()) {
            tmp.delete()
        }
        context.assets.open(assetName).use { input ->
            FileOutputStream(tmp).use { output ->
                input.copyTo(output, bufferSize = 64 * 1024)
                output.fd.sync()
            }
        }
        if (dest.exists()) {
            dest.delete()
        }
        if (!tmp.renameTo(dest)) {
            error("Failed to move copied asset to ${dest.absolutePath}")
        }
        return dest
    }

    private fun readMono16kPcm16Wav(wavFile: File): FloatArray {
        val bytes = wavFile.readBytes()
        if (bytes.size < 44) {
            error("WAV file too small (${bytes.size} bytes)")
        }
        val headerTag = String(bytes, 0, 4, Charsets.US_ASCII)
        val waveTag = String(bytes, 8, 4, Charsets.US_ASCII)
        if (headerTag != "RIFF" || waveTag != "WAVE") {
            error("Invalid WAV header")
        }

        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12
        var audioFormat = -1
        var channels = -1
        var sampleRate = -1
        var bitsPerSample = -1
        var dataOffset = -1
        var dataLength = 0

        while (offset + 8 <= bytes.size) {
            val chunkId = String(bytes, offset, 4, Charsets.US_ASCII)
            val chunkSize = buf.getInt(offset + 4).toLong() and 0xFFFFFFFFL
            val payloadOffset = offset + 8
            if (payloadOffset > bytes.size) break

            when (chunkId) {
                "fmt " -> {
                    if (payloadOffset + 16 > bytes.size) {
                        error("Truncated WAV fmt chunk")
                    }
                    audioFormat = buf.getShort(payloadOffset).toInt() and 0xFFFF
                    channels = buf.getShort(payloadOffset + 2).toInt() and 0xFFFF
                    sampleRate = buf.getInt(payloadOffset + 4)
                    bitsPerSample = buf.getShort(payloadOffset + 14).toInt() and 0xFFFF
                }
                "data" -> {
                    dataOffset = payloadOffset
                    val available = (bytes.size - payloadOffset).toLong()
                    dataLength = minOf(chunkSize, available).toInt()
                    break
                }
            }

            val paddedSize = chunkSize + (chunkSize and 1L)
            val next = payloadOffset + paddedSize
            if (next > Int.MAX_VALUE) break
            offset = next.toInt()
        }

        if (audioFormat != 1 || channels != 1 || sampleRate != SAMPLE_RATE_HZ || bitsPerSample != 16) {
            error(
                "Unsupported WAV format (fmt=$audioFormat, ch=$channels, rate=$sampleRate, bits=$bitsPerSample); expected 16 kHz mono PCM16"
            )
        }
        if (dataOffset < 0 || dataLength < 2) {
            error("WAV file contains no PCM data")
        }

        val sampleCount = dataLength / 2
        val pcm = FloatArray(sampleCount)
        for (i in 0 until sampleCount) {
            val sample = buf.getShort(dataOffset + i * 2)
            pcm[i] = sample / 32768.0f
        }
        return pcm
    }
}
