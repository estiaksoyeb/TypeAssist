package com.typeassist.app.voice

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class LiveSilence30sInstrumentedTest {

    @Test
    fun sessionSurvives30SecondPauseWhenModelInstalled() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val voiceConfig = VoiceSettingsStore.loadVoiceConfig(context)
        val modelId = voiceConfig.selectedModelId.ifBlank { "en-ru-uk" }
        val files = VoiceModelStore.resolveActiveModelFiles(context, modelId)
        assumeTrue("Skip pause survival test until a model + VAD are downloaded on device", files != null)

        val (modelFile, vadFile) = files!!
        val lang = VoiceModelStore.probeModelLanguages(modelFile, vadFile).getOrThrow().first()
        val chunkSize = 1600
        val silenceChunk = FloatArray(chunkSize)
        val toneChunk = FloatArray(chunkSize) { i -> (sin(i * 0.05) * 0.02).toFloat() }
        val state = TinyAsrSessionState()

        val handle = TinyAsrNative.sessionCreate(modelFile.absolutePath, vadFile.absolutePath, null, lang, 0)
        assertTrue("sessionCreate must return non-zero handle", handle != 0L)

        try {
            repeat(5) {
                state.applyEvents(TinyAsrNative.sessionPush(handle, toneChunk))
            }
            repeat(300) { // 30 seconds of silence
                state.applyEvents(TinyAsrNative.sessionPush(handle, silenceChunk))
            }
            repeat(5) {
                state.applyEvents(TinyAsrNative.sessionPush(handle, toneChunk))
            }
            state.applyEvents(TinyAsrNative.sessionFinish(handle))
        } finally {
            TinyAsrNative.sessionFree(handle)
        }
    }
}
