package com.typeassist.app.voice

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import kotlin.math.sqrt

internal object DebugVoiceBridge {
    private const val TAG = "BgMicProbe"
    private const val ACTION_TEST_BG_MIC = "com.typeassist.app.debug.TEST_BG_MIC"

    private var receiver: BroadcastReceiver? = null

    fun onServiceConnected(service: AccessibilityService) {
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == ACTION_TEST_BG_MIC) {
                    runMicProbe(service)
                }
            }
        }
        val filter = IntentFilter(ACTION_TEST_BG_MIC)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            service.registerReceiver(r, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            service.registerReceiver(r, filter)
        }
        receiver = r
        Log.i(TAG, "DebugVoiceBridge connected; probe receiver registered")
    }

    fun onAccessibilityEvent(service: AccessibilityService, event: AccessibilityEvent) {
        // Probe stage: nothing yet
    }

    fun isSuppressingTriggers(): Boolean = false

    fun onInterrupt() {}

    fun onDestroy(service: AccessibilityService) {
        receiver?.let {
            try {
                service.unregisterReceiver(it)
            } catch (_: Throwable) {
            }
        }
        receiver = null
    }

    @SuppressLint("MissingPermission")
    private fun runMicProbe(service: AccessibilityService) {
        Thread({
            val fgPkg = service.rootInActiveWindow?.packageName?.toString() ?: "unknown"
            val sampleRate = 16_000
            val chunkSamples = 1600
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val bufBytes = maxOf(minBuf, chunkSamples * 2 * 4)
            var ar: AudioRecord? = null
            try {
                ar = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufBytes
                )
                if (ar.state != AudioRecord.STATE_INITIALIZED) {
                    Log.e(TAG, "fg=$fgPkg AudioRecord init failed state=${ar.state}")
                    return@Thread
                }
                ar.startRecording()
                if (ar.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    Log.e(TAG, "fg=$fgPkg AudioRecord startRecording failed state=${ar.recordingState}")
                    return@Thread
                }

                val buf = ShortArray(chunkSamples)
                var totalSamples = 0
                var nonZero = 0
                var minVal = Int.MAX_VALUE
                var maxVal = Int.MIN_VALUE
                var sumSq = 0.0
                var silencedAny = false

                for (i in 0 until 15) {
                    val n = ar.read(buf, 0, chunkSamples, AudioRecord.READ_BLOCKING)
                    if (n <= 0) {
                        Log.e(TAG, "fg=$fgPkg read chunk $i returned $n")
                        break
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val cfg = ar.activeRecordingConfiguration
                        if (cfg?.isClientSilenced == true) {
                            silencedAny = true
                        }
                    }
                    totalSamples += n
                    for (k in 0 until n) {
                        val s = buf[k].toInt()
                        if (s != 0) nonZero++
                        if (s < minVal) minVal = s
                        if (s > maxVal) maxVal = s
                        sumSq += s.toDouble() * s.toDouble()
                    }
                }
                val rms = if (totalSamples > 0) sqrt(sumSq / totalSamples) else 0.0
                Log.i(
                    TAG,
                    "RESULT fg=$fgPkg samples=$totalSamples nonZero=$nonZero min=$minVal max=$maxVal rms=${"%.2f".format(rms)} clientSilenced=$silencedAny"
                )
            } catch (t: Throwable) {
                Log.e(TAG, "fg=$fgPkg exception: ${t.message}", t)
            } finally {
                try {
                    if (ar?.recordingState == AudioRecord.RECORDSTATE_RECORDING) ar.stop()
                } catch (_: Throwable) {
                }
                try {
                    ar?.release()
                } catch (_: Throwable) {
                }
            }
        }, "BgMicProbe").start()
    }
}
