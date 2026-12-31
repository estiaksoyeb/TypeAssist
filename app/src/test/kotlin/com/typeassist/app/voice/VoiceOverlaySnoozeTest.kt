package com.typeassist.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceOverlaySnoozeTest {

    @Test
    fun snoozeWindowLastsExactTenMinutes() {
        val start = 1_000_000L
        val until = start + VoiceOverlaySnooze.SNOOZE_DURATION_MS

        assertEquals(600_000L, VoiceOverlaySnooze.SNOOZE_DURATION_MS)
        assertTrue(VoiceOverlaySnooze.isSnoozed(start, until))
        assertTrue(VoiceOverlaySnooze.isSnoozed(until - 1L, until))
        assertEquals(1L, VoiceOverlaySnooze.remainingSnoozeMs(until - 1L, until))

        assertFalse(VoiceOverlaySnooze.isSnoozed(until, until))
        assertEquals(0L, VoiceOverlaySnooze.remainingSnoozeMs(until + 5000L, until))
    }

    @Test
    fun durationMsForMinutesUsesConfiguredValueAndDefaultsNonPositive() {
        assertEquals(60_000L, VoiceOverlaySnooze.durationMsForMinutes(1))
        assertEquals(300_000L, VoiceOverlaySnooze.durationMsForMinutes(5))
        assertEquals(1_800_000L, VoiceOverlaySnooze.durationMsForMinutes(30))
        assertEquals(3_600_000L, VoiceOverlaySnooze.durationMsForMinutes(60))
        assertEquals(600_000L, VoiceOverlaySnooze.durationMsForMinutes(0))
        assertEquals(600_000L, VoiceOverlaySnooze.durationMsForMinutes(-5))
    }

    @Test
    fun dismissTargetDetectsCenterAndBoundaryCorrectly() {
        val targetX = 540
        val targetY = 2100
        val radius = 150

        assertTrue(VoiceOverlaySnooze.isInsideDismissTarget(540, 2100, targetX, targetY, radius))
        assertTrue(VoiceOverlaySnooze.isInsideDismissTarget(540, 1950, targetX, targetY, radius))
        assertFalse(VoiceOverlaySnooze.isInsideDismissTarget(540, 1949, targetX, targetY, radius))
        assertFalse(VoiceOverlaySnooze.isInsideDismissTarget(700, 2100, targetX, targetY, radius))
    }
}
