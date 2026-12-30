package com.typeassist.app.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class TinyAsrControllerCapTest {

    @Test
    fun computeMaxSamplesCalculatesExactSampleCapOrUnlimited() {
        assertEquals(9_600_000L, TinyAsrLiveController.computeMaxSamples(600, 16_000))
        assertEquals(1_920_000L, TinyAsrLiveController.computeMaxSamples(120, 16_000))
        assertEquals(Long.MAX_VALUE, TinyAsrLiveController.computeMaxSamples(0, 16_000))
        assertEquals(Long.MAX_VALUE, TinyAsrLiveController.computeMaxSamples(-1, 16_000))
    }
}
