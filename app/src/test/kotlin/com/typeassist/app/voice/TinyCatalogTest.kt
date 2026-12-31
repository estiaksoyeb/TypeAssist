package com.typeassist.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TinyCatalogTest {

    @Test
    fun pinnedDigestsExistFor38Packs() {
        assertEquals(38, TinyCatalog.packs.size)
        val en = TinyCatalog.findPack("en-ru-uk")!!
        assertEquals(33_400_935L, en.compressedBytes)
        assertEquals(38_257_705, en.expandedBytes)
        assertEquals(64, en.gzSha256.length)
        assertEquals(listOf("en", "ru", "uk"), en.languages)
        assertTrue(en.downloadUrl.endsWith("/models/en-ru-uk.tzf.gz"))
    }

    @Test
    fun asrLanguageCodeMapsUiVariants() {
        assertEquals("zh-Hans", TinyCatalog.asrLanguageCode("zh"))
        assertEquals("uz-Latn", TinyCatalog.asrLanguageCode("uz"))
        assertEquals("ku-Kurmanji", TinyCatalog.asrLanguageCode("ku"))
        assertEquals("ku-Sorani", TinyCatalog.asrLanguageCode("ckb"))
        assertEquals("no-Bokmål", TinyCatalog.asrLanguageCode("nb"))
        assertEquals("en", TinyCatalog.asrLanguageCode("en"))
    }

    @Test
    fun searchMatchesByLanguageAndTitle() {
        val french = TinyCatalog.search("fr")
        assertTrue(french.any { it.id == "fr-de" })

        val spanish = TinyCatalog.search("Spanish")
        assertTrue(spanish.any { it.id == "en-es-it-pt" })
    }

    @Test
    fun sanitizeSafeFileNameRejectsTraversal() {
        assertEquals("fr-de.tzf", TinyCatalog.sanitizeSafeFileName("fr-de.tzf.gz"))
        assertEquals("custom.tzf", TinyCatalog.sanitizeSafeFileName("/sdcard/Download/custom"))
        assertNull(TinyCatalog.sanitizeSafeFileName("../evil.tzf"))
        assertNull(TinyCatalog.sanitizeSafeFileName(".."))
        assertNull(TinyCatalog.sanitizeSafeFileName(""))
    }
}
