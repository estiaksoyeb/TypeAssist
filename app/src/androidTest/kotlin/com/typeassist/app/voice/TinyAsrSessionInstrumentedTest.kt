package com.typeassist.app.voice

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.min

@RunWith(AndroidJUnit4::class)
class TinyAsrSessionInstrumentedTest {

    @Test
    fun session100msChunksMatchesFileApi() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val (modelFile, vadFile) = TinyAsrTester.ensureModelAndVadFiles(context)
        val languages = TinyAsrTester.probeModelLanguages(modelFile, vadFile).getOrThrow()
        Log.i(TAG, "Probed languages for ${modelFile.name}: $languages")
        assertTrue("Model should report 'en' in languages: $languages", "en" in languages)

        val singleThreadResult = runBlocking {
            TinyAsrTester.transcribeSample(context, language = "en", threads = 1)
        }.getOrThrow()
        val autoBigCoreResult = runBlocking {
            TinyAsrTester.transcribeSample(context, language = "en", threads = 0)
        }.getOrThrow()
        Log.i(
            TAG,
            "Thread benchmark sample_en.wav: threads=1 load=%.1fms decode=%.1fms | threads=0(big-cores) load=%.1fms decode=%.1fms"
                .format(singleThreadResult.modelLoadMs, singleThreadResult.decodeMs, autoBigCoreResult.modelLoadMs, autoBigCoreResult.decodeMs)
        )
        assertEquals(singleThreadResult.transcript, autoBigCoreResult.transcript)
        val fileResult = autoBigCoreResult
        val pcm = TinyAsrTester.readSampleWavPcm(context)

        val chunkSize = 1600 // 100 ms at 16 kHz
        val state = TinyAsrSessionState()
        var firstPartialChunk = -1
        var firstPartialPushMs = 0.0
        var firstCommitChunk = -1
        var maxPushMs = 0.0
        var totalPushMs = 0.0
        var chunkCount = 0

        val loadStartNs = System.nanoTime()
        val handle = TinyAsrNative.sessionCreate(modelFile.absolutePath, vadFile.absolutePath)
        val loadMs = (System.nanoTime() - loadStartNs) / 1e6
        assertTrue("sessionCreate should return non-zero handle", handle != 0L)

        try {
            var offset = 0
            while (offset < pcm.size) {
                val end = min(offset + chunkSize, pcm.size)
                val chunk = pcm.copyOfRange(offset, end)
                val t0 = System.nanoTime()
                val eventsJson = TinyAsrNative.sessionPush(handle, chunk)
                val pushMs = (System.nanoTime() - t0) / 1e6
                totalPushMs += pushMs
                if (pushMs > maxPushMs) maxPushMs = pushMs

                val prevCommitted = state.committedText()
                state.applyEvents(eventsJson)
                val nowText = state.renderText()
                if (firstPartialChunk < 0 && nowText.isNotEmpty()) {
                    firstPartialChunk = chunkCount
                    firstPartialPushMs = pushMs
                    Log.i(TAG, "First partial at chunk=$chunkCount (${chunkCount * 100} ms): '$nowText'")
                }
                if (firstCommitChunk < 0 && state.committedText().length > prevCommitted.length) {
                    firstCommitChunk = chunkCount
                    Log.i(TAG, "First commit at chunk=$chunkCount (${chunkCount * 100} ms): '${state.committedText()}'")
                }

                chunkCount += 1
                offset = end
            }

            val finishT0 = System.nanoTime()
            val finishJson = TinyAsrNative.sessionFinish(handle)
            val finishMs = (System.nanoTime() - finishT0) / 1e6
            state.applyEvents(finishJson)

            val sessionTranscript = state.renderText()
            Log.i(
                TAG,
                "loadMs=%.1f avgPushMs=%.2f maxPushMs=%.2f finishMs=%.1f firstPartialChunk=%d (push=%.1f ms) firstCommitChunk=%d"
                    .format(loadMs, totalPushMs / chunkCount, maxPushMs, finishMs, firstPartialChunk, firstPartialPushMs, firstCommitChunk)
            )
            Log.i(TAG, "File API   : ${fileResult.transcript}")
            Log.i(TAG, "Session API: $sessionTranscript")

            assertTrue("Session transcript should not be empty", sessionTranscript.isNotBlank())
            assertEquals(fileResult.transcript, sessionTranscript)
        } finally {
            TinyAsrNative.sessionFree(handle)
        }
    }

    companion object {
        private const val TAG = "TinyAsrSessionTest"
    }
}
