package com.typeassist.app.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal enum class LiveDictationStatus {
    Idle,
    Loading,
    Listening,
    Finishing,
    Processing
}

internal enum class DictationMode {
    Live,
    Record
}

internal class TinyAsrLiveController(
    private val appContext: Context,
    private val onStatusChanged: (LiveDictationStatus) -> Unit,
    private val onTextChanged: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onCompleted: (String) -> Unit = {},
    private val onCancelled: () -> Unit = {},
    private val onMaxDurationReached: () -> Unit = {}
) {
    private sealed interface QueueItem {
        class Audio(val pcm: FloatArray) : QueueItem
        data object EndOfStream : QueueItem
    }

    private val mainHandler = Handler(Looper.getMainLooper())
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
        mode: DictationMode = DictationMode.Live,
        language: String = TinyAsrDebugPrefs.getSelectedLanguage(appContext),
        threads: Int = TinyAsrDebugPrefs.getThreadCount(appContext),
        paraPath: String? = TinyAsrTester.resolveParaFile(appContext)?.absolutePath,
        maxDurationSec: Int = TinyAsrDebugPrefs.getMaxRecordingSeconds(appContext)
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

        val resolvedLang = language.trim().ifEmpty { TinyAsrDebugPrefs.DEFAULT_LANGUAGE }
        val maxSamples = computeMaxSamples(maxDurationSec, TinyAsrTester.SAMPLE_RATE_HZ)
        val runId = currentRunId.incrementAndGet()
        Log.i(TAG, "start runId=$runId mode=$mode lang=$resolvedLang threads=$threads maxSec=$maxDurationSec")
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
                        existingText, resolvedLang, threads, paraPath, maxSamples, runId, releaseBusyOnce
                    )
                    DictationMode.Record -> runRecordAndTranscribeLoop(
                        existingText, resolvedLang, threads, paraPath, maxSamples, runId, releaseBusyOnce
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
                current == LiveDictationStatus.Processing
            ) {
                return
            }
            val nextStatus = if (activeModeRef.get() == DictationMode.Record) {
                LiveDictationStatus.Processing
            } else {
                LiveDictationStatus.Finishing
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
        language: String,
        threads: Int,
        paraPath: String?,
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
            val (modelFile, vadFile) = TinyAsrTester.ensureModelAndVadFiles(appContext)
            if (stopRequested.get() || cancelled.get() || currentRunId.get() != runId) {
                return
            }

            handle = TinyAsrNative.sessionCreate(
                modelPath = modelFile.absolutePath,
                vadPath = vadFile.absolutePath,
                paraPath = paraPath,
                lang = language,
                threads = threads
            )
            if (handle == 0L) {
                postToMain(runId) { onError("Failed to create TinyASR session") }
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
                val msg = t.message ?: t.toString()
                postToMain(runId) { onError(msg) }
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
        language: String,
        threads: Int,
        paraPath: String?,
        maxSamples: Long,
        runId: Long,
        releaseBusyOnce: () -> Unit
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
                val finalText = TinyAsrSessionState.composeDictation(prefix, "")
                succeeded = true
                postToMain(runId) {
                    onTextChanged(finalText)
                    onCompleted(finalText)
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

            val (modelFile, vadFile) = TinyAsrTester.ensureModelAndVadFiles(appContext)
            if (cancelled.get() || currentRunId.get() != runId) {
                return
            }

            val rawJson = TinyAsrNative.transcribe(
                modelPath = modelFile.absolutePath,
                vadPath = vadFile.absolutePath,
                paraPath = paraPath,
                lang = language,
                threads = threads,
                pcm = fullPcm
            )
            if (cancelled.get() || currentRunId.get() != runId) {
                return
            }

            val parsed = TinyAsrTester.parseTranscribeResult(
                rawJson,
                totalSamples.toDouble() / TinyAsrTester.SAMPLE_RATE_HZ
            )
            val finalText = TinyAsrSessionState.composeDictation(prefix, parsed.transcript)
            succeeded = true
            postToMain(runId) {
                onTextChanged(finalText)
                onCompleted(finalText)
            }
        } catch (t: Throwable) {
            if (!cancelled.get() && currentRunId.get() == runId) {
                val msg = t.message ?: t.toString()
                postToMain(runId) { onError(msg) }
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
        val sampleRate = TinyAsrTester.SAMPLE_RATE_HZ
        val chunkSamples = sampleRate / 10 // 1600 samples = 100 ms at 16 kHz
        val minBufBytes = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBufBytes <= 0) {
            postToMain(runId) { onError("Unsupported AudioRecord configuration (minBufferSize=$minBufBytes)") }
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
                postToMain(runId) { onError("Failed to initialize AudioRecord") }
                return
            }

            audioRecord.startRecording()
            if (audioRecord.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                postToMain(runId) { onError("Failed to start audio recording") }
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
                        postToMain(runId) { onError("AudioRecord read failed (code=$read)") }
                    }
                    break
                }
            }
            Log.i(
                TAG,
                "Audio loop exit runId=$runId capturing=${capturing.get()} stop=${stopRequested.get()} cancel=${cancelled.get()}"
            )
        } catch (se: SecurityException) {
            Log.e(TAG, "Audio SecurityException runId=$runId", se)
            postToMain(runId) {
                onError("Microphone permission denied: ${se.message ?: "RECORD_AUDIO required"}")
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Audio capture Throwable runId=$runId", t)
            postToMain(runId) {
                onError("Audio capture failed: ${t.message ?: t.toString()}")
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
        private const val TAG = "TinyAsrController"
        private val globalBusy = AtomicBoolean(false)
        private val nativeSessionLock = Any()

        fun isAnySessionActive(): Boolean = globalBusy.get()

        fun computeMaxSamples(maxDurationSec: Int, sampleRateHz: Int): Long {
            if (maxDurationSec <= 0 || sampleRateHz <= 0) return Long.MAX_VALUE
            return maxDurationSec.toLong() * sampleRateHz.toLong()
        }
    }
}
