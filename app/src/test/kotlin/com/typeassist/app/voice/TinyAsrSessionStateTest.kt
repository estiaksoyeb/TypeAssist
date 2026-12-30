package com.typeassist.app.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class TinyAsrSessionStateTest {

    @Test
    fun partialUpdatesReplaceWithoutDuplicatingCommitted() {
        val state = TinyAsrSessionState()

        state.applyEvents("""[{"type":"partial","open":[{"text":"Hel","start":0.1,"end":0.3}],"tail":[{"text":"lo","start":0.3,"end":0.4,"join":true}]}]""")
        assertEquals("Hello", state.renderText())

        state.applyEvents("""[{"type":"partial","open":[{"text":"Hello,","start":0.1,"end":0.4}],"tail":[{"text":"world","start":0.4,"end":0.7}]}]""")
        assertEquals("Hello, world", state.renderText())

        state.applyEvents("""[{"type":"commit","words":[{"text":"Hello,","start":0.1,"end":0.4}]},{"type":"partial","open":[],"tail":[{"text":"world","start":0.4,"end":0.7}]}]""")
        assertEquals("Hello,", state.committedText())
        assertEquals("Hello, world", state.renderText())

        state.applyEvents("""[{"type":"commit","words":[{"text":"world.","start":0.4,"end":0.7}]},{"type":"partial","open":[],"tail":[]}]""")
        assertEquals("Hello, world.", state.renderText())
    }

    @Test
    fun composeWithPrefixPreservesExistingText() {
        val state = TinyAsrSessionState()
        state.applyEvents("""[{"type":"commit","words":[{"text":"testing","start":0.1,"end":0.5}]}]""")

        assertEquals("testing", state.composeWithPrefix(""))
        assertEquals("Note: testing", state.composeWithPrefix("Note:"))
        assertEquals("Note: testing", state.composeWithPrefix("Note: "))
        assertEquals("Note:\ntesting", state.composeWithPrefix("Note:\n"))
    }
}
