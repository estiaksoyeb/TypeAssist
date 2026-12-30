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
    Finishing
}

internal class TinyAsrLiveController(
    private val appContext: Context,
    private val onStatusChanged: (LiveDictationStatus) -> Unit,
    private val onTextChanged: (String) -> Unit,
    private val onError: (String) -> Unit
) {
    private sealed interface QueueItem {
        class Audio(val pcm: FloatArray) : QueueItem
        data object EndOfStream : QueueItem
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val statusRef = AtomicReference(LiveDictationStatus.Idle)
    private val stopRequested = AtomicBoolean(false)
    private val capturing = AtomicBoolean(false)

    fun start(existingText: String) {
        if (!statusRef.compareAndSet(LiveDictationStatus.Idle, LiveDictationStatus.Loading)) {
            return
        }

        stopRequested.set(false)
        capturing.set(false)
        mainHandler.post { onStatusChanged(LiveDictationStatus.Loading) }

        Thread({
            runSessionLoop(existingText)
        }, "TinyAsrSessionThread").start()
    }

    fun stop() {
        while (true) {
            val current = statusRef.get()
            if (current == LiveDictationStatus.Idle || current == LiveDictationStatus.Finishing) {
                return
            }
            if (statusRef.compareAndSet(current, LiveDictationStatus.Finishing)) {
                stopRequested.set(true)
                capturing.set(false)
                mainHandler.post { onStatusChanged(LiveDictationStatus.Finishing) }
                return
            }
        }
    }

    private fun runSessionLoop(prefix: String) {
        var handle = 0L
        var audioThread: Thread? = null
        val queue = LinkedBlockingQueue<QueueItem>()
        val state = TinyAsrSessionState()

        try {
            val (modelFile, vadFile) = TinyAsrTester.ensureModelAndVadFiles(appContext)
            if (stopRequested.get()) {
                return
            }

            handle = TinyAsrNative.sessionCreate(modelFile.absolutePath, vadFile.absolutePath)
            if (handle == 0L) {
                postError("Failed to create TinyASR session")
                return
            }

            if (stopRequested.get()) {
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
                        val eventsJson = TinyAsrNative.sessionPush(handle, item.pcm)
                        if (state.applyEvents(eventsJson)) {
                            postText(state.composeWithPrefix(prefix))
                        }
                    }
                    QueueItem.EndOfStream -> break
                }
            }

            val finishJson = TinyAsrNative.sessionFinish(handle)
            if (state.applyEvents(finishJson)) {
                postText(state.composeWithPrefix(prefix))
            }
        } catch (t: Throwable) {
            postError(t.message ?: t.toString())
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
            statusRef.set(LiveDictationStatus.Idle)
            mainHandler.post { onStatusChanged(LiveDictationStatus.Idle) }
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
            while (capturing.get() && !stopRequested.get()) {
                val read = audioRecord.read(shortBuf, 0, chunkSamples, AudioRecord.READ_BLOCKING)
                if (read > 0) {
                    if (!markedListening) {
                        markedListening = true
                        if (!stopRequested.get() &&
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
                    if (capturing.get() && !stopRequested.get()) {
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
}
