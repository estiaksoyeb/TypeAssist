package com.typeassist.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.typeassist.app.data.VoiceConfig
import java.io.File

class LanguagePlanTest {

    @Test
    fun allCodesCoversAllCatalogLanguagesWithCommonFirst() {
        assertTrue(LanguagePlan.allCodes.size >= 70)
        assertEquals("en", LanguagePlan.allCodes.first())
    }

    @Test
    fun packsForEnglishPrioritizeEnRuUk() {
        val englishPacks = LanguagePlan.packsForLanguage("en")
        assertEquals("en-ru-uk", englishPacks.first().id)
        assertTrue(englishPacks.any { it.id == "en-es-it-pt" })
    }

    @Test
    fun suggestPackPrefersInstalledThenPartialThenDefault() {
        val suggestedInstalled = LanguagePlan.suggestPack(
            code = "en",
            installedIds = setOf("en-es-it-pt"),
            partialIds = emptySet()
        )
        assertEquals("en-es-it-pt", suggestedInstalled?.id)

        val suggestedPartial = LanguagePlan.suggestPack(
            code = "en",
            installedIds = emptySet(),
            partialIds = setOf("en-fa")
        )
        assertEquals("en-fa", suggestedPartial?.id)

        val suggestedDefault = LanguagePlan.suggestPack("fr", emptySet(), emptySet())
        assertEquals("fr-de", suggestedDefault?.id)
    }

    @Test
    fun resolveLanguageForPackPreservesSupportedOrFallsBackCleanly() {
        assertEquals("zh-Hans", LanguagePlan.resolveLanguageForPack("zh", listOf("zh-Hans", "zh-Hant")))
        assertEquals("fr", LanguagePlan.resolveLanguageForPack("en", listOf("fr", "de")))
    }

    @Test
    fun shortLabelFormatsUppercaseLanguageCodes() {
        assertEquals("EN", LanguagePlan.shortLabel("en"))
        assertEquals("BN", LanguagePlan.shortLabel("bn"))
        assertEquals("FR", LanguagePlan.shortLabel("fr"))
        assertEquals("ZHT", LanguagePlan.shortLabel("zh-Hant"))
    }

    @Test
    fun floatingPillLanguageHiddenWhenZeroOrOneSelectedAndCyclesWhenMultiple() {
        assertNull(VoiceLanguageSwitcher.floatingPillLabel(VoiceConfig(language = "en", quickLanguages = mutableListOf())))
        assertNull(VoiceLanguageSwitcher.floatingPillLabel(VoiceConfig(language = "en", quickLanguages = mutableListOf("en"))))

        val two = VoiceConfig(language = "en", quickLanguages = mutableListOf("en", "bn"))
        assertEquals("EN", VoiceLanguageSwitcher.floatingPillLabel(two))
        assertEquals("bn", VoiceLanguageSwitcher.nextLanguage("en", two.quickLanguages))
        assertEquals("en", VoiceLanguageSwitcher.nextLanguage("bn", two.quickLanguages))

        val three = listOf("en", "bn", "fr")
        assertEquals("bn", VoiceLanguageSwitcher.nextLanguage("en", three))
        assertEquals("fr", VoiceLanguageSwitcher.nextLanguage("bn", three))
        assertEquals("en", VoiceLanguageSwitcher.nextLanguage("fr", three))
        assertEquals("en", VoiceLanguageSwitcher.nextLanguage("ar", three))
    }

    @Test
    fun resolveModelIdPrefersCurrentModelOtherwiseFindsInstalledPack() {
        val enPack = InstalledVoiceModel(
            id = "en-ru-uk",
            file = File("en-ru-uk.tzf"),
            fileName = "en-ru-uk.tzf",
            sizeBytes = 100L,
            isActive = true,
            catalogPack = null,
            languages = listOf("en", "ru", "uk")
        )
        val bnPack = InstalledVoiceModel(
            id = "bn",
            file = File("bn.tzf"),
            fileName = "bn.tzf",
            sizeBytes = 100L,
            isActive = false,
            catalogPack = null,
            languages = listOf("bn")
        )
        val installed = listOf(enPack, bnPack)

        assertEquals("en-ru-uk", VoiceLanguageSwitcher.resolveModelIdForLanguage("ru", "en-ru-uk", installed))
        assertEquals("bn", VoiceLanguageSwitcher.resolveModelIdForLanguage("bn", "en-ru-uk", installed))
        assertNull(VoiceLanguageSwitcher.resolveModelIdForLanguage("fr", "en-ru-uk", installed))
    }
}
