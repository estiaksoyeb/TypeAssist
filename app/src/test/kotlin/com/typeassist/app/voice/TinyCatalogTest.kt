package com.typeassist.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TinyCatalogTest {

    @Test
    fun bundledDefaultPackIsPresentAndMultiLang() {
        val pack = TinyCatalog.findPack("en-ru-uk.tzf")
        assertEquals(listOf("en", "ru", "uk"), pack?.languages)
        assertTrue(pack!!.downloadUrl.endsWith("/models/en-ru-uk.tzf.gz"))
    }

    @Test
    fun searchMatchesByLanguageAndDisplayName() {
        val french = TinyCatalog.search("fr")
        assertTrue(french.any { it.fileName == "fr-de.tzf" })

        val spanish = TinyCatalog.search("Spanish")
        assertTrue(spanish.any { it.fileName == "en-es-it-pt.tzf" })
    }

    @Test
    fun sanitizeSafeFileNameStripsTraversalAndGz() {
        assertEquals("fr-de.tzf", TinyCatalog.sanitizeSafeFileName("fr-de.tzf.gz"))
        assertEquals("custom.tzf", TinyCatalog.sanitizeSafeFileName("/sdcard/Download/custom"))
        assertNull(TinyCatalog.sanitizeSafeFileName("../evil.tzf"))
        assertNull(TinyCatalog.sanitizeSafeFileName(""))
    }
}
