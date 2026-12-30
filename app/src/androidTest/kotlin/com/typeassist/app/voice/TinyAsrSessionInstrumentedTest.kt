package com.typeassist.app.voice

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.min
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class TinyAsrSessionInstrumentedTest {

    @Test
    fun session100msChunksMatchesFileApiWhenModelInstalled() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val voiceConfig = VoiceSettingsStore.loadVoiceConfig(context)
        val modelId = voiceConfig.selectedModelId.ifBlank { "en-ru-uk" }
        val files = VoiceModelStore.resolveActiveModelFiles(context, modelId)
        assumeTrue("Skip live JNI verification until a model + VAD are downloaded on device", files != null)

        val (modelFile, vadFile) = files!!
        val languages = VoiceModelStore.probeModelLanguages(modelFile, vadFile).getOrThrow()
        assertTrue("Model should report at least one language", languages.isNotEmpty())
        val lang = languages.first()

        // Generate 3s deterministic PCM when no bundled WAV exists in production APK.
        val pcm = FloatArray(16_000 * 3) { i -> (sin(i * 0.05) * 0.02).toFloat() }
        val fileJson = TinyAsrNative.transcribe(modelFile.absolutePath, vadFile.absolutePath, null, lang, 0, pcm)
        val fileParsed = Gson().fromJson(fileJson, NativeTranscribeResponse::class.java)
        assertTrue("File API should succeed: $fileJson", fileParsed.ok)

        val chunkSize = 1600
        val state = TinyAsrSessionState()
        val handle = TinyAsrNative.sessionCreate(modelFile.absolutePath, vadFile.absolutePath, null, lang, 0)
        assertTrue("sessionCreate should return non-zero handle", handle != 0L)

        try {
            var offset = 0
            while (offset < pcm.size) {
                val end = min(offset + chunkSize, pcm.size)
                state.applyEvents(TinyAsrNative.sessionPush(handle, pcm.copyOfRange(offset, end)))
                offset = end
            }
            state.applyEvents(TinyAsrNative.sessionFinish(handle))
            Log.i(TAG, "lang=$lang file='${fileParsed.transcript}' session='${state.renderText()}'")
            assertEquals(fileParsed.transcript.orEmpty(), state.renderText())
        } finally {
            TinyAsrNative.sessionFree(handle)
        }
    }

    companion object {
        private const val TAG = "TinyAsrSessionTest"
    }
}
