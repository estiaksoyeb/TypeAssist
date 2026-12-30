package com.typeassist.app.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class SnippetMacroEngineTest {

    // 2026-12-30T14:05:00Z
    private val fixedDate = Date(1798639500000L)
    private val utc = TimeZone.getTimeZone("UTC")

    @Test
    fun testCustomDateAndDateTimeTokens() {
        val out = SnippetMacroEngine.resolveSynchronousTokens(
            template = "Date: #{date:dd/MM/yyyy} | ISO: #{dateTime:yyyy-MM-dd}",
            dateFormatPattern = "EEEE, MMM d",
            timeFormatPattern = "yyyy-MM-dd HH:mm",
            now = fixedDate,
            locale = Locale.US,
            timeZone = utc
        )
        assertEquals("Date: 30/12/2026 | ISO: 2026-12-30", out)
    }

    @Test
    fun testDefaultDateTimeTokensAndInvalidPatternFallback() {
        val out = SnippetMacroEngine.resolveSynchronousTokens(
            template = "#{date} | #{time} | #{now} | #{date:INVALID_PATTERN_[[}",
            dateFormatPattern = "yyyy-MM-dd",
            timeFormatPattern = "HH:mm",
            now = fixedDate,
            locale = Locale.US,
            timeZone = utc
        )
        assertEquals("2026-12-30 | 14:05 | 14:05 | 2026-12-30", out)
    }

    @Test
    fun testDirectClipboardWithDollarSignsAndCursorAfterClipboard() {
        val plan = SnippetMacroEngine.plan(
            prefix = "Hi ",
            template = "Item: #{clipboard}\nPhone: +1#{cursor}\nNote: ok",
            suffix = "!",
            directClipboard = "Widget $3.00",
            dateFormatPattern = "yyyy-MM-dd",
            timeFormatPattern = "HH:mm",
            now = fixedDate,
            locale = Locale.US,
            timeZone = utc
        )
        assertFalse(plan.needsActionPaste)
        assertEquals("Hi Item: Widget $3.00\nPhone: +1\nNote: ok!", plan.text)
        assertTrue(plan.hasCursor)
        assertEquals(plan.text.indexOf("\nNote: ok!"), plan.cursorIndex)
    }

    @Test
    fun testClipboardFallbackComputesAdjustedCursorAfterPaste() {
        val plan = SnippetMacroEngine.plan(
            prefix = "",
            template = "Origin: #{clipboard}\nPhone: #{cursor}\nDone",
            suffix = "",
            directClipboard = null,
            dateFormatPattern = "yyyy-MM-dd",
            timeFormatPattern = "HH:mm",
            now = fixedDate,
            locale = Locale.US,
            timeZone = utc
        )
        assertTrue(plan.needsActionPaste)
        assertEquals("Origin: \nPhone: \nDone", plan.text)
        assertEquals("Origin: ".length, plan.clipInsertIndex)
        assertFalse(plan.cursorBeforeClip)

        val pasted = "742 Evergreen Terrace"
        val afterPaste = plan.text.substring(0, plan.clipInsertIndex) +
            pasted +
            plan.text.substring(plan.clipInsertIndex)
        val finalCursor = SnippetMacroEngine.computeFinalCursor(plan, pasted.length, afterPaste.length)
        assertEquals(afterPaste.indexOf("\nDone"), finalCursor)
    }

    @Test
    fun testCursorBeforeClipboardIsUnaffectedByPasteLength() {
        val plan = SnippetMacroEngine.plan(
            prefix = "",
            template = "To: #{cursor}\nRef: #{clipboard}",
            suffix = "",
            directClipboard = null,
            dateFormatPattern = "yyyy-MM-dd",
            timeFormatPattern = "HH:mm",
            now = fixedDate,
            locale = Locale.US,
            timeZone = utc
        )
        assertTrue(plan.needsActionPaste)
        assertTrue(plan.cursorBeforeClip)
        val finalCursor = SnippetMacroEngine.computeFinalCursor(plan, pastedDelta = 42, totalLength = 100)
        assertEquals("To: ".length, finalCursor)
    }

    @Test
    fun testPlainSnippetLeavesTextUnchanged() {
        assertFalse(SnippetMacroEngine.containsMacros("Just plain text"))
        val plan = SnippetMacroEngine.plan(
            prefix = "a ",
            template = "hello",
            suffix = " b",
            directClipboard = null,
            dateFormatPattern = "yyyy-MM-dd",
            timeFormatPattern = "HH:mm",
            now = fixedDate,
            locale = Locale.US,
            timeZone = utc
        )
        assertFalse(plan.needsActionPaste)
        assertFalse(plan.hasCursor)
        assertEquals("a hello b", plan.text)
    }
}
