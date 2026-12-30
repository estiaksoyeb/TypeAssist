package com.typeassist.app.voice.cloud

import com.typeassist.app.data.SpeechServerProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SpeechServerClientTest {

    @Test
    fun providerPresetsMatchExpectedEndpointsAndDetection() {
        assertEquals(0, SpeechProviderPresets.indexOf("https://api.groq.com/openai/v1/audio/transcriptions"))
        assertEquals(1, SpeechProviderPresets.indexOf("api.openai.com"))
        assertEquals(4, SpeechProviderPresets.indexOf(SpeechProviderPresets.GEMINI_ENDPOINT))
        assertEquals(-1, SpeechProviderPresets.indexOf("http://127.0.0.1:8080/inference"))

        assertTrue(SpeechProviderPresets.isChatCompletions(SpeechProviderPresets.GEMINI_ENDPOINT))
        assertFalse(SpeechProviderPresets.isChatCompletions("https://api.openai.com/v1/audio/transcriptions"))
        assertEquals("https://api.example.com", SpeechProviderPresets.redactOrigin("https://user:pass@api.example.com/v1/audio?token=secret"))
    }

    @Test
    fun wavRoundTripPreservesMono16kFormat() {
        val temp = File.createTempFile("typeassist_wav_test", ".wav")
        try {
            val samples = FloatArray(1600) { i -> if (i % 2 == 0) 0.25f else -0.25f }
            WavAudioWriter.writePcm16Wav(samples, temp)
            val parsed = WavAudioWriter.parseMono16kPcm16Wav(temp)
            assertEquals(1600, parsed.size)
            assertTrue(parsed[0] > 0.2f)
            assertTrue(parsed[1] < -0.2f)

            val probe = WavAudioWriter.silentProbeWavBytes()
            assertEquals(44 + 3200, probe.size)
        } finally {
            temp.delete()
        }
    }

    @Test
    fun parserHandlesJsonTextChatAndErrors() {
        assertEquals("hello world", TranscriptionResponseParser.extractText("  hello world  "))
        assertEquals("from json", TranscriptionResponseParser.extractText("""{"text":"  from json "}"""))
        assertEquals(
            "from chat",
            TranscriptionResponseParser.extractText(
                """{"choices":[{"finish_reason":"stop","message":{"content":"from chat"}}]}"""
            )
        )
        assertEquals(
            "bad key",
            TranscriptionResponseParser.errorMessage("""{"error":{"message":"bad   key"}}""")
        )
    }

    @Test
    fun effectiveLanguageSkipsAutoAndTakesPrimaryCode() {
        val profile = SpeechServerProfile(languages = "ru, en")
        assertEquals("ru", SpeechServerClient.effectiveLanguage(profile))
        assertEquals("", SpeechServerClient.effectiveLanguage(SpeechServerProfile(languages = "auto")))
        assertEquals("fr", SpeechServerClient.effectiveLanguage(profile, overrideLang = "fr"))
    }
}
