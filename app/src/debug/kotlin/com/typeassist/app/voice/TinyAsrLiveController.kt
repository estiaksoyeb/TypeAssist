package com.typeassist.app.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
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
    private val onCancelled: () -> Unit = {}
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

    fun start(existingText: String, mode: DictationMode = DictationMode.Live): Boolean {
        if (!globalActive.compareAndSet(false, true)) {
            return false
        }
        if (!statusRef.compareAndSet(LiveDictationStatus.Idle, LiveDictationStatus.Loading)) {
            globalActive.set(false)
            return false
        }

        activeModeRef.set(mode)
        stopRequested.set(false)
        cancelled.set(false)
        capturing.set(false)
        mainHandler.post { onStatusChanged(LiveDictationStatus.Loading) }

        Thread({
            when (mode) {
                DictationMode.Live -> runLiveSessionLoop(existingText)
                DictationMode.Record -> runRecordAndTranscribeLoop(existingText)
            }
        }, "TinyAsrSessionThread").start()
        return true
    }

    fun stop() {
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
                stopRequested.set(true)
                capturing.set(false)
                mainHandler.post { onStatusChanged(nextStatus) }
                return
            }
        }
    }

    fun cancel() {
        cancelled.set(true)
        stopRequested.set(true)
        capturing.set(false)
        while (true) {
            val current = statusRef.get()
            if (current == LiveDictationStatus.Idle || current == LiveDictationStatus.Finishing) {
                return
            }
            if (statusRef.compareAndSet(current, LiveDictationStatus.Finishing)) {
                mainHandler.post { onStatusChanged(LiveDictationStatus.Finishing) }
                return
            }
        }
    }

    private fun runLiveSessionLoop(prefix: String) {
        var handle = 0L
        var audioThread: Thread? = null
        val queue = LinkedBlockingQueue<QueueItem>()
        val state = TinyAsrSessionState()
        var succeeded = false

        try {
            val (modelFile, vadFile) = TinyAsrTester.ensureModelAndVadFiles(appContext)
            if (stopRequested.get() || cancelled.get()) {
                return
            }

            handle = TinyAsrNative.sessionCreate(modelFile.absolutePath, vadFile.absolutePath)
            if (handle == 0L) {
                postError("Failed to create TinyASR session")
                return
            }

            if (stopRequested.get() || cancelled.get()) {
                return
            }

            capturing.set(true)
            audioThread = Thread({
                runAudioCaptureLoop(queue)
            }, "TinyAsrAudioThread").also { it.start() }

            while (true) {
                val item = queue.take()
                when (item) {
                    is QueueItem.Audio -> {
                        if (cancelled.get()) continue
                        val eventsJson = TinyAsrNative.sessionPush(handle, item.pcm)
                        if (!cancelled.get() && state.applyEvents(eventsJson)) {
                            postText(state.composeWithPrefix(prefix))
                        }
                    }
                    QueueItem.EndOfStream -> break
                }
            }

            if (!cancelled.get()) {
                val finishJson = TinyAsrNative.sessionFinish(handle)
                state.applyEvents(finishJson)
                val finalText = state.composeWithPrefix(prefix)
                postText(finalText)
                succeeded = true
                mainHandler.post { onCompleted(finalText) }
            }
        } catch (t: Throwable) {
            if (!cancelled.get()) {
                postError(t.message ?: t.toString())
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
            val wasCancelled = cancelled.get()
            statusRef.set(LiveDictationStatus.Idle)
            globalActive.set(false)
            mainHandler.post {
                onStatusChanged(LiveDictationStatus.Idle)
                if (wasCancelled && !succeeded) {
                    onCancelled()
                }
            }
        }
    }

    private fun runRecordAndTranscribeLoop(prefix: String) {
        var audioThread: Thread? = null
        val queue = LinkedBlockingQueue<QueueItem>()
        val chunks = ArrayList<FloatArray>()
        var totalSamples = 0
        var succeeded = false

        try {
            if (stopRequested.get() || cancelled.get()) {
                return
            }

            capturing.set(true)
            audioThread = Thread({
                runAudioCaptureLoop(queue)
            }, "TinyAsrAudioThread").also { it.start() }

            while (true) {
                val item = queue.take()
                when (item) {
                    is QueueItem.Audio -> {
                        if (!cancelled.get()) {
                            chunks.add(item.pcm)
                            totalSamples += item.pcm.size
                        }
                    }
                    QueueItem.EndOfStream -> break
                }
            }

            if (cancelled.get()) {
                return
            }

            if (totalSamples == 0) {
                val finalText = TinyAsrSessionState.composeDictation(prefix, "")
                succeeded = true
                mainHandler.post {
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
            if (cancelled.get()) {
                return
            }

            val rawJson = TinyAsrNative.transcribe(
                modelFile.absolutePath,
                vadFile.absolutePath,
                fullPcm
            )
            if (cancelled.get()) {
                return
            }

            val parsed = TinyAsrTester.parseTranscribeResult(
                rawJson,
                totalSamples.toDouble() / TinyAsrTester.SAMPLE_RATE_HZ
            )
            val finalText = TinyAsrSessionState.composeDictation(prefix, parsed.transcript)
            succeeded = true
            mainHandler.post {
                onTextChanged(finalText)
                onCompleted(finalText)
            }
        } catch (t: Throwable) {
            if (!cancelled.get()) {
                postError(t.message ?: t.toString())
            }
        } finally {
            chunks.clear()
            capturing.set(false)
            try {
                audioThread?.join(1500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            val wasCancelled = cancelled.get()
            statusRef.set(LiveDictationStatus.Idle)
            globalActive.set(false)
            mainHandler.post {
                onStatusChanged(LiveDictationStatus.Idle)
                if (wasCancelled && !succeeded) {
                    onCancelled()
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun runAudioCaptureLoop(queue: LinkedBlockingQueue<QueueItem>) {
        val sampleRate = TinyAsrTester.SAMPLE_RATE_HZ
        val chunkSamples = sampleRate / 10 // 1600 samples = 100 ms at 16 kHz
        val minBufBytes = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBufBytes <= 0) {
            postError("Unsupported AudioRecord configuration (minBufferSize=$minBufBytes)")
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
                postError("Failed to initialize AudioRecord")
                return
            }

            audioRecord.startRecording()
            if (audioRecord.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                postError("Failed to start audio recording")
                return
            }

            val shortBuf = ShortArray(chunkSamples)
            while (capturing.get() && !stopRequested.get() && !cancelled.get()) {
                val read = audioRecord.read(shortBuf, 0, chunkSamples, AudioRecord.READ_BLOCKING)
                if (read > 0) {
                    if (!markedListening) {
                        markedListening = true
                        if (!stopRequested.get() && !cancelled.get() &&
                            statusRef.compareAndSet(LiveDictationStatus.Loading, LiveDictationStatus.Listening)
                        ) {
                            mainHandler.post { onStatusChanged(LiveDictationStatus.Listening) }
                        }
                    }
                    val pcm = FloatArray(read)
                    for (i in 0 until read) {
                        pcm[i] = shortBuf[i] / 32768.0f
                    }
                    queue.put(QueueItem.Audio(pcm))
                } else if (read < 0) {
                    if (capturing.get() && !stopRequested.get() && !cancelled.get()) {
                        postError("AudioRecord read failed (code=$read)")
                    }
                    break
                }
            }
        } catch (se: SecurityException) {
            postError("Microphone permission denied: ${se.message ?: "RECORD_AUDIO required"}")
        } catch (t: Throwable) {
            postError("Audio capture failed: ${t.message ?: t.toString()}")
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

    private fun postText(text: String) {
        mainHandler.post { onTextChanged(text) }
    }

    private fun postError(message: String) {
        mainHandler.post { onError(message) }
    }

    companion object {
        private val globalActive = AtomicBoolean(false)

        fun isAnySessionActive(): Boolean = globalActive.get()
    }
}
