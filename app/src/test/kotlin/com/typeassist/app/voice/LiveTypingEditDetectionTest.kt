package com.typeassist.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTypingEditDetectionTest {

    @Test
    fun programmaticActionSetTextIsNotManualEdit() {
        assertFalse(
            LiveFieldEditDetector.isManualFieldEdit(
                actual = "Hello world",
                lastWritten = "Hello world",
                previousWritten = "Hello",
                withinGrace = false,
                removedMoreThanAdded = false
            )
        )
        assertFalse(
            LiveFieldEditDetector.isManualFieldEdit(
                actual = "Hel...",
                lastWritten = "Hello.",
                previousWritten = "Hel...",
                withinGrace = true,
                removedMoreThanAdded = true
            )
        )
        assertFalse(
            LiveFieldEditDetector.isManualFieldEdit(
                actual = "Hello...",
                lastWritten = "Hello.",
                previousWritten = "Hello...",
                withinGrace = false,
                removedMoreThanAdded = true,
                withinSuppress = true,
                matchesRecentProgrammatic = true
            )
        )
    }

    @Test
    fun typingDeletingAndPastingOutsideGraceAreDetectedAsManualEdits() {
        assertTrue(
            LiveFieldEditDetector.isManualFieldEdit(
                actual = "Hello world!",
                lastWritten = "Hello world",
                previousWritten = "Hello",
                withinGrace = false,
                removedMoreThanAdded = false
            )
        )
        assertTrue(
            LiveFieldEditDetector.isManualFieldEdit(
                actual = "Hello worl",
                lastWritten = "Hello world",
                previousWritten = "Hello",
                withinGrace = false,
                removedMoreThanAdded = true
            )
        )
        assertTrue(
            LiveFieldEditDetector.isManualFieldEdit(
                actual = "Hello",
                lastWritten = "Hello world",
                previousWritten = "Hello",
                withinGrace = false,
                removedMoreThanAdded = true,
                withinSuppress = true,
                matchesRecentProgrammatic = true
            )
        )
        assertTrue(
            LiveFieldEditDetector.isManualFieldEdit(
                actual = "Hello pasted world",
                lastWritten = "Hello world",
                previousWritten = "Hello",
                withinGrace = false,
                removedMoreThanAdded = false
            )
        )
    }

    @Test
    fun terminalSanitizerStripsNewlinesOnlyForTerminalPackages() {
        assertEquals(
            "echo hello world",
            LiveFieldEditDetector.sanitizeForTarget("echo hello\nworld\r\n", "com.termux")
        )
        assertEquals(
            "line1\nline2",
            LiveFieldEditDetector.sanitizeForTarget("line1\nline2", "com.google.android.keep")
        )
    }
}
