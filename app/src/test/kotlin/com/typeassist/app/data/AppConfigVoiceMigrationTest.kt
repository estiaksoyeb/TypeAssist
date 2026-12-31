package com.typeassist.app.data

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppConfigVoiceMigrationTest {

    @Test
    fun legacyJsonWithoutVoiceConfigNormalizesToCleanDefaults() {
        val legacyJson = """{"isAppEnabled":true,"provider":"gemini","apiKey":"k","model":"m"}"""
        val parsed = Gson().fromJson(legacyJson, AppConfig::class.java)
        val normalized = normalizeAppConfig(parsed)

        assertNotNull(normalized.voiceConfig)
        assertFalse(normalized.voiceConfig.enabled)
        assertEquals(VOICE_MODE_ON_DEVICE, normalized.voiceConfig.engineMode)
        assertEquals("", normalized.voiceConfig.selectedModelId)
        assertEquals("en", normalized.voiceConfig.language)
        assertEquals(600, normalized.voiceConfig.maxRecordingSeconds)
        assertEquals(10, normalized.voiceConfig.swipeDismissMinutes)
        assertTrue(normalized.voiceConfig.isShowOnFieldFocusEnabled())
        assertTrue(normalized.voiceConfig.isShowOnKeyboardVisibleEnabled())
        assertTrue(normalized.voiceConfig.speechProfiles.isNotEmpty())
        assertEquals("default", normalized.voiceConfig.activeSpeechProfile().id)
    }

    @Test
    fun legacyVoiceConfigWithoutVisibilityFlagsDefaultsBothToTrue() {
        val preTriggerVoiceJson = """{"isAppEnabled":true,"voiceConfig":{"enabled":true}}"""
        val parsed = Gson().fromJson(preTriggerVoiceJson, AppConfig::class.java)
        val normalized = normalizeAppConfig(parsed)

        assertTrue(normalized.voiceConfig.isShowOnFieldFocusEnabled())
        assertTrue(normalized.voiceConfig.isShowOnKeyboardVisibleEnabled())
    }

    @Test
    fun backupSpeechProfileResolvesOnlyConfiguredNonSelfProfile() {
        val p1 = SpeechServerProfile(id = "p1", name = "Groq", endpoint = "https://api.groq.com/openai/v1/audio/transcriptions", apiKey = "k1", backupProfileId = "p2")
        val p2 = SpeechServerProfile(id = "p2", name = "Local", endpoint = "http://127.0.0.1:8080/inference", noApiKeyNeeded = true)
        val vc = VoiceConfig(activeSpeechProfileId = "p1", speechProfiles = mutableListOf(p1, p2))

        assertEquals("p2", vc.backupSpeechProfile()?.id)

        p2.noApiKeyNeeded = false
        p2.apiKey = ""
        assertEquals(null, vc.backupSpeechProfile())
    }

    @Test
    fun floatingVoiceRequiresBothMasterSwitchAndVoiceToggle() {
        assertFalse(AppConfig(isAppEnabled = false, voiceConfig = VoiceConfig(enabled = false)).isVoiceOverlayActive())
        assertFalse(AppConfig(isAppEnabled = false, voiceConfig = VoiceConfig(enabled = true)).isVoiceOverlayActive())
        assertFalse(AppConfig(isAppEnabled = true, voiceConfig = VoiceConfig(enabled = false)).isVoiceOverlayActive())
        assertTrue(AppConfig(isAppEnabled = true, voiceConfig = VoiceConfig(enabled = true)).isVoiceOverlayActive())
    }
}
