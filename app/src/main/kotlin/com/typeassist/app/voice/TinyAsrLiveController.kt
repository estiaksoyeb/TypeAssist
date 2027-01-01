package com.typeassist.app.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.gson.Gson
import com.typeassist.app.R
import com.typeassist.app.data.SpeechServerProfile
import com.typeassist.app.data.VoiceConfig
import com.typeassist.app.voice.cloud.SpeechServerClient
import com.typeassist.app.voice.cloud.WavAudioWriter
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.log10
import kotlin.math.sqrt

internal enum class LiveDictationStatus {
    Idle,
    Loading,
    Listening,
    Finishing,
    Processing,
    Uploading
}

internal enum class DictationMode {
    Live,
    Record,
    ServerRecord
}

internal class TinyAsrLiveController(
    private val appContext: Context,
    private val onStatusChanged: (LiveDictationStatus) -> Unit,
    private val onTextChanged: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onCompleted: (String) -> Unit = {},
    private val onCancelled: () -> Unit = {},
    private val onMaxDurationReached: () -> Unit = {},
    private val onInfoToast: (String) -> Unit = {},
    private val onAudioLevel: (Float) -> Unit = {}
) {
    private sealed interface QueueItem {
        class Audio(val pcm: FloatArray) : QueueItem
        data object EndOfStream : QueueItem
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val gson = Gson()
    private val statusRef = AtomicReference(LiveDictationStatus.Idle)
    private val stopRequested = AtomicBoolean(false)
    private val cancelled = AtomicBoolean(false)
    private val capturing = AtomicBoolean(false)
    private val activeModeRef = AtomicReference(DictationMode.Live)
    private val currentRunId = AtomicLong(0L)
    private val notifyOnExit = AtomicBoolean(true)

    @Volatile
    private var activeBusyRelease: (() -> Unit)? = null

    fun start(
        existingText: String,
        mode: DictationMode,
        voiceConfig: VoiceConfig = VoiceSettingsStore.loadVoiceConfig(appContext)
    ): Boolean {
        if (!globalBusy.compareAndSet(false, true)) {
            return false
        }

        val busyReleased = AtomicBoolean(false)
        val releaseBusyOnce = {
            if (busyReleased.compareAndSet(false, true)) {
                globalBusy.set(false)
            }
        }

        val maxSamples = computeMaxSamples(voiceConfig.maxRecordingSeconds, SAMPLE_RATE_HZ)
        val runId = currentRunId.incrementAndGet()
        Log.i(TAG, "start runId=$runId mode=$mode model=${voiceConfig.selectedModelId} lang=${voiceConfig.language}")
        activeBusyRelease = releaseBusyOnce
        activeModeRef.set(mode)
        stopRequested.set(false)
        cancelled.set(false)
        capturing.set(false)
        notifyOnExit.set(true)
        statusRef.set(LiveDictationStatus.Loading)
        postToMain(runId) { onStatusChanged(LiveDictationStatus.Loading) }

        Thread({
            synchronized(nativeSessionLock) {
                when (mode) {
                    DictationMode.Live -> runLiveSessionLoop(
                        existingText, voiceConfig, maxSamples, runId, releaseBusyOnce
                    )
                    DictationMode.Record -> runRecordAndTranscribeLoop(
                        existingText, voiceConfig, maxSamples, runId, releaseBusyOnce
                    )
                    DictationMode.ServerRecord -> runServerRecordLoop(
                        existingText, voiceConfig, maxSamples, runId, releaseBusyOnce
                    )
                }
            }
        }, "TinyAsrSessionThread").start()
        return true
    }

    fun stop(reason: String = "caller") {
        while (true) {
            val current = statusRef.get()
            if (current == LiveDictationStatus.Idle ||
                current == LiveDictationStatus.Finishing ||
                current == LiveDictationStatus.Processing ||
                current == LiveDictationStatus.Uploading
            ) {
                return
            }
            val nextStatus = when (activeModeRef.get()) {
                DictationMode.Live -> LiveDictationStatus.Finishing
                DictationMode.Record -> LiveDictationStatus.Processing
                DictationMode.ServerRecord -> LiveDictationStatus.Uploading
            }
            if (statusRef.compareAndSet(current, nextStatus)) {
                val runId = currentRunId.get()
                Log.i(TAG, "stop runId=$runId reason=$reason prev=$current next=$nextStatus")
                stopRequested.set(true)
                capturing.set(false)
                postToMain(runId) { onStatusChanged(nextStatus) }
                return
            }
        }
    }

    fun cancel(notify: Boolean = true, reason: String = "caller") {
        Log.i(TAG, "cancel runId=${currentRunId.get()} notify=$notify reason=$reason")
        cancelled.set(true)
        stopRequested.set(true)
        capturing.set(false)
        activeBusyRelease?.invoke()

        if (!notify) {
            notifyOnExit.set(false)
            currentRunId.incrementAndGet()
            statusRef.set(LiveDictationStatus.Idle)
            return
        }

        val runId = currentRunId.get()
        while (true) {
            val current = statusRef.get()
            if (current == LiveDictationStatus.Idle || current == LiveDictationStatus.Finishing) {
                return
            }
            if (statusRef.compareAndSet(current, LiveDictationStatus.Finishing)) {
                postToMain(runId) { onStatusChanged(LiveDictationStatus.Finishing) }
                return
            }
        }
    }

    private fun runLiveSessionLoop(
        prefix: String,
        voiceConfig: VoiceConfig,
        maxSamples: Long,
        runId: Long,
        releaseBusyOnce: () -> Unit
    ) {
        var handle = 0L
        var audioThread: Thread? = null
        val queue = LinkedBlockingQueue<QueueItem>()
        val state = TinyAsrSessionState()
        var succeeded = false

        try {
            val files = VoiceModelStore.resolveActiveModelFiles(appContext, voiceConfig.selectedModelId)
            if (files == null) {
                postToMain(runId) {
                    onError(appContext.getString(R.string.voice_toast_no_model))
                }
                return
            }
            if (stopRequested.get() || cancelled.get() || currentRunId.get() != runId) {
                return
            }

            val (modelFile, vadFile) = files
            val paraPath = VoiceModelStore.resolveParaFileIfEnabled(appContext, voiceConfig.tinyParEnabled)?.absolutePath
            val lang = TinyCatalog.asrLanguageCode(voiceConfig.language.ifBlank { "en" })
            handle = TinyAsrNative.sessionCreate(
                modelPath = modelFile.absolutePath,
                vadPath = vadFile.absolutePath,
                paraPath = paraPath,
                lang = lang,
                threads = voiceConfig.threads
            )
            if (handle == 0L) {
                postToMain(runId) { onError(appContext.getString(R.string.voice_err_session_create_failed)) }
                return
            }

            if (stopRequested.get() || cancelled.get() || currentRunId.get() != runId) {
                return
            }

            capturing.set(true)
            audioThread = Thread({
                runAudioCaptureLoop(queue, runId, maxSamples)
            }, "TinyAsrAudioThread").also { it.start() }

            while (true) {
                val item = queue.take()
                when (item) {
                    is QueueItem.Audio -> {
                        if (cancelled.get() || currentRunId.get() != runId) continue
                        val eventsJson = TinyAsrNative.sessionPush(handle, item.pcm)
                        if (!cancelled.get() && currentRunId.get() == runId && state.applyEvents(eventsJson)) {
                            val updated = state.composeWithPrefix(prefix)
                            postToMain(runId) { onTextChanged(updated) }
                        }
                    }
                    QueueItem.EndOfStream -> break
                }
            }

            if (!cancelled.get() && currentRunId.get() == runId) {
                val finishJson = TinyAsrNative.sessionFinish(handle)
                state.applyEvents(finishJson)
                val finalText = state.composeWithPrefix(prefix)
                succeeded = true
                postToMain(runId) {
                    onTextChanged(finalText)
                    onCompleted(finalText)
                }
            }
        } catch (t: Throwable) {
            if (!cancelled.get() && currentRunId.get() == runId) {
                postToMain(runId) { onError(t.message ?: t.toString()) }
            }
        } finally {
            capturing.set(false)
            try {
                audioThread?.join(1500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            if (handle != 0L) {
                TinyAsrNative.sessionFree(handle)
            }
            finishRunCleanup(runId, succeeded, releaseBusyOnce)
        }
    }

    private fun runRecordAndTranscribeLoop(
        prefix: String,
        voiceConfig: VoiceConfig,
        maxSamples: Long,
        runId: Long,
        releaseBusyOnce: () -> Unit
    ) {
        val files = VoiceModelStore.resolveActiveModelFiles(appContext, voiceConfig.selectedModelId)
        if (files == null) {
            postToMain(runId) {
                onError(appContext.getString(R.string.voice_toast_no_model))
            }
            finishRunCleanup(runId, false, releaseBusyOnce)
            return
        }

        captureAllChunks(maxSamples, runId, releaseBusyOnce) { fullPcm ->
            val (modelFile, vadFile) = files
            val paraPath = VoiceModelStore.resolveParaFileIfEnabled(appContext, voiceConfig.tinyParEnabled)?.absolutePath
            val lang = TinyCatalog.asrLanguageCode(voiceConfig.language.ifBlank { "en" })

            val rawJson = TinyAsrNative.transcribe(
                modelPath = modelFile.absolutePath,
                vadPath = vadFile.absolutePath,
                paraPath = paraPath,
                lang = lang,
                threads = voiceConfig.threads,
                pcm = fullPcm
            )
            val parsed = gson.fromJson(rawJson, NativeTranscribeResponse::class.java)
                ?: error(appContext.getString(R.string.voice_err_invalid_native_response))
            if (!parsed.ok) error(parsed.error ?: appContext.getString(R.string.voice_err_transcription_failed))
            val cleanedTranscript = TinyAsrSessionState.sanitizeTrailingFullStop(parsed.transcript.orEmpty())
            TinyAsrSessionState.composeDictation(prefix, cleanedTranscript)
        }
    }

    private fun runServerRecordLoop(
        prefix: String,
        voiceConfig: VoiceConfig,
        maxSamples: Long,
        runId: Long,
        releaseBusyOnce: () -> Unit
    ) {
        val primary: SpeechServerProfile = voiceConfig.activeSpeechProfile()
        if (!primary.isConfigured()) {
            postToMain(runId) {
                onError(appContext.getString(R.string.voice_toast_server_not_configured))
            }
            finishRunCleanup(runId, false, releaseBusyOnce)
            return
        }
        val backup: SpeechServerProfile? = voiceConfig.backupSpeechProfile()

        captureAllChunks(maxSamples, runId, releaseBusyOnce) { fullPcm ->
            val wavFile = File(appContext.cacheDir, "voice_upload_$runId.wav")
            val languageOverride = if (VoiceLanguageSwitcher.effectiveQuickLanguages(voiceConfig).size >= 2) {
                voiceConfig.language.trim().ifEmpty { null }
            } else {
                null
            }
            try {
                WavAudioWriter.writePcm16Wav(fullPcm, wavFile, SAMPLE_RATE_HZ)
                val outcome = SpeechServerClient.transcribeWithFailover(
                    context = appContext,
                    primary = primary,
                    backup = backup,
                    wavFile = wavFile,
                    languageOverride = languageOverride
                )
                val (transcript, usedBackupName) = outcome.getOrThrow()
                if (!usedBackupName.isNullOrBlank()) {
                    postToMain(runId) { onInfoToast(appContext.getString(R.string.voice_toast_used_backup, usedBackupName)) }
                }
                TinyAsrSessionState.composeDictation(prefix, transcript)
            } finally {
                wavFile.delete()
            }
        }
    }

    private fun captureAllChunks(
        maxSamples: Long,
        runId: Long,
        releaseBusyOnce: () -> Unit,
        processAudio: (FloatArray) -> String
    ) {
        var audioThread: Thread? = null
        val queue = LinkedBlockingQueue<QueueItem>()
        val chunks = ArrayList<FloatArray>()
        var totalSamples = 0
        var succeeded = false

        try {
            if (stopRequested.get() || cancelled.get() || currentRunId.get() != runId) {
                return
            }

            capturing.set(true)
            audioThread = Thread({
                runAudioCaptureLoop(queue, runId, maxSamples)
            }, "TinyAsrAudioThread").also { it.start() }

            while (true) {
                val item = queue.take()
                when (item) {
                    is QueueItem.Audio -> {
                        if (!cancelled.get() && currentRunId.get() == runId) {
                            chunks.add(item.pcm)
                            totalSamples += item.pcm.size
                        }
                    }
                    QueueItem.EndOfStream -> break
                }
            }

            if (cancelled.get() || currentRunId.get() != runId) {
                return
            }

            if (totalSamples == 0) {
                succeeded = true
                postToMain(runId) {
                    onTextChanged("")
                    onCompleted("")
                }
                return
            }

            val fullPcm = FloatArray(totalSamples)
            var offset = 0
            for (chunk in chunks) {
                chunk.copyInto(fullPcm, destinationOffset = offset)
                offset += chunk.size
            }
            chunks.clear()

            val finalText = processAudio(fullPcm)
            if (cancelled.get() || currentRunId.get() != runId) {
                return
            }

            succeeded = true
            postToMain(runId) {
                onTextChanged(finalText)
                onCompleted(finalText)
            }
        } catch (t: Throwable) {
            if (!cancelled.get() && currentRunId.get() == runId) {
                postToMain(runId) { onError(t.message ?: t.toString()) }
            }
        } finally {
            chunks.clear()
            capturing.set(false)
            try {
                audioThread?.join(1500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            finishRunCleanup(runId, succeeded, releaseBusyOnce)
        }
    }

    private fun finishRunCleanup(
        runId: Long,
        succeeded: Boolean,
        releaseBusyOnce: () -> Unit
    ) {
        releaseBusyOnce()
        if (currentRunId.get() != runId || !notifyOnExit.get()) {
            return
        }
        val wasCancelled = cancelled.get()
        statusRef.set(LiveDictationStatus.Idle)
        postToMain(runId) {
            onStatusChanged(LiveDictationStatus.Idle)
            if (wasCancelled && !succeeded) {
                onCancelled()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun runAudioCaptureLoop(
        queue: LinkedBlockingQueue<QueueItem>,
        runId: Long,
        maxSamples: Long
    ) {
        val sampleRate = SAMPLE_RATE_HZ
        val chunkSamples = sampleRate / 10 // 1600 samples = 100 ms
        val minBufBytes = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBufBytes <= 0) {
            postToMain(runId) { onError(appContext.getString(R.string.voice_err_audio_config, minBufBytes)) }
            queue.put(QueueItem.EndOfStream)
            return
        }

        val bufferBytes = maxOf(minBufBytes, chunkSamples * 2 * 4)
        var audioRecord: AudioRecord? = null
        var markedListening = false

        try {
            audioRecord = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes
            )
            if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                postToMain(runId) { onError(appContext.getString(R.string.voice_err_audio_init)) }
                return
            }

            audioRecord.startRecording()
            if (audioRecord.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                postToMain(runId) { onError(appContext.getString(R.string.voice_err_audio_start)) }
                return
            }

            val shortBuf = ShortArray(chunkSamples)
            var capturedSamples = 0L
            while (capturing.get() && !stopRequested.get() && !cancelled.get() && currentRunId.get() == runId) {
                val read = audioRecord.read(shortBuf, 0, chunkSamples, AudioRecord.READ_BLOCKING)
                if (read > 0) {
                    if (!markedListening) {
                        markedListening = true
                        if (!stopRequested.get() && !cancelled.get() &&
                            currentRunId.get() == runId &&
                            statusRef.compareAndSet(LiveDictationStatus.Loading, LiveDictationStatus.Listening)
                        ) {
                            postToMain(runId) { onStatusChanged(LiveDictationStatus.Listening) }
                        }
                    }
                    val level = normalizeAudioLevel(shortBuf, read)
                    if (!stopRequested.get() && !cancelled.get()) {
                        postToMain(runId) { onAudioLevel(level) }
                    }
                    val remaining = maxSamples - capturedSamples
                    val keepCount = if (remaining <= 0L) 0 else minOf(read.toLong(), remaining).toInt()
                    if (keepCount > 0) {
                        val pcm = FloatArray(keepCount)
                        for (i in 0 until keepCount) {
                            pcm[i] = shortBuf[i] / 32768.0f
                        }
                        queue.put(QueueItem.Audio(pcm))
                        capturedSamples += keepCount
                    }
                    if (capturedSamples >= maxSamples) {
                        Log.i(TAG, "Max duration reached runId=$runId samples=$capturedSamples")
                        postToMain(runId) { onMaxDurationReached() }
                        stop("max_duration")
                        break
                    }
                } else if (read < 0) {
                    Log.e(TAG, "AudioRecord read failed code=$read runId=$runId")
                    if (capturing.get() && !stopRequested.get() && !cancelled.get() && currentRunId.get() == runId) {
                        postToMain(runId) { onError(appContext.getString(R.string.voice_err_audio_read, read)) }
                    }
                    break
                }
            }
        } catch (se: SecurityException) {
            postToMain(runId) {
                val detail = se.message?.takeIf { it.isNotBlank() }
                    ?: appContext.getString(R.string.voice_err_mic_required_fallback)
                onError(appContext.getString(R.string.voice_err_mic_denied, detail))
            }
        } catch (t: Throwable) {
            postToMain(runId) {
                onError(appContext.getString(R.string.voice_err_audio_capture, t.message ?: t.toString()))
            }
        } finally {
            try {
                if (audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    audioRecord.stop()
                }
            } catch (_: IllegalStateException) {
            }
            try {
                audioRecord?.release()
            } catch (_: Throwable) {
            }
            postToMain(runId) { onAudioLevel(0f) }
            queue.put(QueueItem.EndOfStream)
        }
    }

    private fun postToMain(runId: Long, block: () -> Unit) {
        mainHandler.post {
            if (currentRunId.get() == runId) {
                block()
            }
        }
    }

    companion object {
        const val SAMPLE_RATE_HZ = 16_000
        private const val TAG = "TinyAsrController"
        private const val MIN_GLOW_DBFS = -46.0
        private const val MAX_GLOW_DBFS = -12.0
        private val globalBusy = AtomicBoolean(false)
        private val nativeSessionLock = Any()

        internal fun normalizeAudioLevel(shortBuf: ShortArray, count: Int): Float {
            if (count <= 0) return 0f
            var sumSq = 0.0
            for (i in 0 until count) {
                val sample = shortBuf[i] / 32768.0f
                sumSq += (sample * sample).toDouble()
            }
            val rms = sqrt(sumSq / count)
            if (rms <= 1e-6) return 0f
            val db = 20.0 * log10(rms)
            val normalized = ((db - MIN_GLOW_DBFS) / (MAX_GLOW_DBFS - MIN_GLOW_DBFS))
                .toFloat()
                .coerceIn(0f, 1f)
            return if (normalized < 0.04f) 0f else normalized
        }

        fun isAnySessionActive(): Boolean = globalBusy.get()

        fun computeMaxSamples(maxDurationSec: Int, sampleRateHz: Int): Long {
            if (maxDurationSec <= 0 || sampleRateHz <= 0) return Long.MAX_VALUE
            return maxDurationSec.toLong() * sampleRateHz.toLong()
        }
    }
}
