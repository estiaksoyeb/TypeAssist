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

    @Test
    fun bengaliDandaDoesNotKeepRedundantAsciiFullStop() {
        val state = TinyAsrSessionState()
        state.applyEvents("""[{"type":"commit","words":[{"text":"আমি","start":0.1,"end":0.3},{"text":"ভালো","start":0.3,"end":0.5},{"text":"আছি।.","start":0.5,"end":0.8}]}]""")
        assertEquals("আমি ভালো আছি।", state.committedText())

        state.applyEvents("""[{"type":"commit","words":[{"text":"তুমি","start":1.0,"end":1.2},{"text":"কেমন","start":1.2,"end":1.5},{"text":"আছো।","start":1.5,"end":1.8},{"text":"...","start":1.8,"end":1.9,"join":true}]}]""")
        assertEquals("আমি ভালো আছি। তুমি কেমন আছো।", state.renderText())

        assertEquals(
            "আমি ভালো আছি। আমি বাড়ি যাচ্ছি।",
            TinyAsrSessionState.sanitizeTrailingFullStop("আমি ভালো আছি।. আমি বাড়ি যাচ্ছি।.")
        )
        assertEquals(
            "তিনি বললেন \"হ্যাঁ।\"",
            TinyAsrSessionState.sanitizeTrailingFullStop("তিনি বললেন \"হ্যাঁ।\"." )
        )
        assertEquals(
            "Hello. Wait... 3.14.",
            TinyAsrSessionState.sanitizeTrailingFullStop("Hello. Wait... 3.14.")
        )
    }
}
