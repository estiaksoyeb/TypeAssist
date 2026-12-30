package com.typeassist.app.voice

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
                withinGrace = true,
                removedMoreThanAdded = false
            )
        )
        assertFalse(
            LiveFieldEditDetector.isManualFieldEdit(
                actual = "Hel...",
                lastWritten = "Hello",
                previousWritten = "Hel...",
                withinGrace = true,
                removedMoreThanAdded = true
            )
        )
    }

    @Test
    fun typingDeletingAndPastingAreDetectedAsManualEdits() {
        assertTrue(
            LiveFieldEditDetector.isManualFieldEdit(
                actual = "Hello world!",
                lastWritten = "Hello world",
                previousWritten = "Hello",
                withinGrace = true,
                removedMoreThanAdded = false
            )
        )
        assertTrue(
            LiveFieldEditDetector.isManualFieldEdit(
                actual = "Hello worl",
                lastWritten = "Hello world",
                previousWritten = "Hello",
                withinGrace = true,
                removedMoreThanAdded = true
            )
        )
        assertTrue(
            LiveFieldEditDetector.isManualFieldEdit(
                actual = "Hello",
                lastWritten = "Hello world",
                previousWritten = "Hello",
                withinGrace = true,
                removedMoreThanAdded = true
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
}
