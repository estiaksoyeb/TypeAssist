package com.typeassist.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
