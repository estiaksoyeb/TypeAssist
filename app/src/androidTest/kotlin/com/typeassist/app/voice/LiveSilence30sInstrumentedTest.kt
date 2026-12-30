package com.typeassist.app.voice

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.min

@RunWith(AndroidJUnit4::class)
class LiveSilence30sInstrumentedTest {

    @Test
    fun sessionSurvives30SecondPauseMidDictation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val (modelFile, vadFile) = TinyAsrTester.ensureModelAndVadFiles(context)
        val pcm = TinyAsrTester.readSampleWavPcm(context)

        val splitSample = 48 * 1600 // ~4.8 s (after first sentence in sample_en.wav)
        val chunkSize = 1600 // 100 ms
        val silenceChunk = FloatArray(chunkSize) // 100 ms of silence
        val state = TinyAsrSessionState()

        val handle = TinyAsrNative.sessionCreate(modelFile.absolutePath, vadFile.absolutePath)
        assertTrue("sessionCreate must return non-zero handle", handle != 0L)

        try {
            // 1. Feed first sentence
            var off = 0
            while (off < splitSample && off < pcm.size) {
                val end = min(off + chunkSize, min(splitSample, pcm.size))
                val ev = TinyAsrNative.sessionPush(handle, pcm.copyOfRange(off, end))
                state.applyEvents(ev)
                off = end
            }
            val afterFirst = state.renderText()
            Log.i(TAG, "After first part: '$afterFirst'")
            assertTrue("First part should produce text", afterFirst.isNotBlank())

            // 2. Feed 30 seconds of silence (300 x 100 ms chunks)
            for (i in 0 until 300) {
                val ev = TinyAsrNative.sessionPush(handle, silenceChunk)
                state.applyEvents(ev)
            }
            val afterSilence = state.renderText()
            Log.i(TAG, "After 30s silence: '$afterSilence'")
            assertTrue("Committed text must remain after 30s pause", afterSilence.isNotBlank())

            // 3. Feed second sentence
            while (off < pcm.size) {
                val end = min(off + chunkSize, pcm.size)
                val ev = TinyAsrNative.sessionPush(handle, pcm.copyOfRange(off, end))
                state.applyEvents(ev)
                off = end
            }
            val finishEv = TinyAsrNative.sessionFinish(handle)
            state.applyEvents(finishEv)

            val finalTranscript = state.renderText()
            Log.i(TAG, "Final after 30s pause: '$finalTranscript'")
            assertTrue(
                "Transcript should contain words from before pause ('Hello')",
                finalTranscript.contains("Hello", ignoreCase = true)
            )
            assertTrue(
                "Transcript should contain words from after 30s pause ('accurately')",
                finalTranscript.contains("accurately", ignoreCase = true)
            )
        } finally {
            TinyAsrNative.sessionFree(handle)
        }
    }

    companion object {
        private const val TAG = "LiveSilence30sTest"
    }
}
