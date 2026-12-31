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

    @Test
    fun accessibilityNodeTextReaderIgnoresMessagingHintLeaksButKeepsRealText() {
        // Standard Android O+ hint flag
        assertEquals(
            "",
            AccessibilityNodeTextReader.resolveActualText(
                rawText = "Message",
                isShowingHintText = true,
                hintText = "Message",
                contentDescription = null,
                selectionStart = -1,
                selectionEnd = -1,
                supportsSetSelection = false,
                supportsMovementGranularity = false
            )
        )

        // Telegram-style custom EditText exposing placeholder in text without isShowingHintText or hintText
        assertEquals(
            "",
            AccessibilityNodeTextReader.resolveActualText(
                rawText = "Broadcast",
                isShowingHintText = false,
                hintText = null,
                contentDescription = null,
                selectionStart = -1,
                selectionEnd = -1,
                supportsSetSelection = false,
                supportsMovementGranularity = false
            )
        )

        // Custom EditText with hintText matching rawText while cursor is absent or at 0
        assertEquals(
            "",
            AccessibilityNodeTextReader.resolveActualText(
                rawText = "Message",
                isShowingHintText = false,
                hintText = "Message",
                contentDescription = null,
                selectionStart = 0,
                selectionEnd = 0,
                supportsSetSelection = true,
                supportsMovementGranularity = false
            )
        )

        // User actually typed the literal word "Broadcast" into a channel field (cursor at end, selection supported)
        assertEquals(
            "Broadcast",
            AccessibilityNodeTextReader.resolveActualText(
                rawText = "Broadcast",
                isShowingHintText = false,
                hintText = "Broadcast",
                contentDescription = null,
                selectionStart = 9,
                selectionEnd = 9,
                supportsSetSelection = true,
                supportsMovementGranularity = true
            )
        )

        // User typed "Hello" and moved cursor to index 0
        assertEquals(
            "Hello",
            AccessibilityNodeTextReader.resolveActualText(
                rawText = "Hello",
                isShowingHintText = false,
                hintText = "Message",
                contentDescription = null,
                selectionStart = 0,
                selectionEnd = 0,
                supportsSetSelection = true,
                supportsMovementGranularity = true
            )
        )
    }

    @Test
    fun floatingVisibilityPolicyRespectsFocusAndKeyboardToggles() {
        // Focus-disabled + keyboard-enabled: stays hidden in Telegram/WhatsApp until keyboard opens.
        assertFalse(
            FloatingVisibilityPolicy.shouldShowWhenIdle(
                showOnFieldFocus = false,
                showOnKeyboardVisible = true,
                isInteractive = true,
                isKeyguardLocked = false,
                hasFocusedPassword = false,
                hasFocusedEditable = true,
                isKeyboardVisible = false,
                isEditorPassword = false
            )
        )
        assertTrue(
            FloatingVisibilityPolicy.shouldShowWhenIdle(
                showOnFieldFocus = false,
                showOnKeyboardVisible = true,
                isInteractive = true,
                isKeyguardLocked = false,
                hasFocusedPassword = false,
                hasFocusedEditable = true,
                isKeyboardVisible = true,
                isEditorPassword = false
            )
        )

        // Focus-enabled + keyboard-disabled: ignores keyboard-only windows without editable focus.
        assertFalse(
            FloatingVisibilityPolicy.shouldShowWhenIdle(
                showOnFieldFocus = true,
                showOnKeyboardVisible = false,
                isInteractive = true,
                isKeyguardLocked = false,
                hasFocusedPassword = false,
                hasFocusedEditable = false,
                isKeyboardVisible = true,
                isEditorPassword = false
            )
        )
        assertTrue(
            FloatingVisibilityPolicy.shouldShowWhenIdle(
                showOnFieldFocus = true,
                showOnKeyboardVisible = false,
                isInteractive = true,
                isKeyguardLocked = false,
                hasFocusedPassword = false,
                hasFocusedEditable = true,
                isKeyboardVisible = false,
                isEditorPassword = false
            )
        )

        // Password fields never show regardless of toggles.
        assertFalse(
            FloatingVisibilityPolicy.shouldShowWhenIdle(
                showOnFieldFocus = true,
                showOnKeyboardVisible = true,
                isInteractive = true,
                isKeyguardLocked = false,
                hasFocusedPassword = true,
                hasFocusedEditable = true,
                isKeyboardVisible = true,
                isEditorPassword = true
            )
        )
        assertFalse(
            FloatingVisibilityPolicy.shouldShowWhenIdle(
                showOnFieldFocus = false,
                showOnKeyboardVisible = true,
                isInteractive = true,
                isKeyguardLocked = false,
                hasFocusedPassword = false,
                hasFocusedEditable = false,
                isKeyboardVisible = true,
                isEditorPassword = true
            )
        )

        // Both disabled: never appears automatically when idle.
        assertFalse(
            FloatingVisibilityPolicy.shouldShowWhenIdle(
                showOnFieldFocus = false,
                showOnKeyboardVisible = false,
                isInteractive = true,
                isKeyguardLocked = false,
                hasFocusedPassword = false,
                hasFocusedEditable = true,
                isKeyboardVisible = true,
                isEditorPassword = false
            )
        )
    }
}
