package com.typeassist.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceOverlayAnchorTest {

    @Test
    fun shouldAnchorRightMatchesScreenHalf() {
        assertFalse(VoiceOverlayAnchor.shouldAnchorRight(pillCenterX = 539, screenWidthPx = 1080))
        assertTrue(VoiceOverlayAnchor.shouldAnchorRight(pillCenterX = 540, screenWidthPx = 1080))
        assertTrue(VoiceOverlayAnchor.shouldAnchorRight(pillCenterX = 950, screenWidthPx = 1080))
    }

    @Test
    fun rightAnchoredPillKeepsRightEdgePinnedWhenWidthShrinksAndExpands() {
        val screenWidth = 1080
        val wideWidth = 240
        val narrowWidth = 140
        val rightMargin = 36

        val wideLeft = VoiceOverlayAnchor.leftEdgeFromParams(
            anchoredRight = true,
            paramX = rightMargin,
            viewWidthPx = wideWidth,
            screenWidthPx = screenWidth
        )
        val narrowLeft = VoiceOverlayAnchor.leftEdgeFromParams(
            anchoredRight = true,
            paramX = rightMargin,
            viewWidthPx = narrowWidth,
            screenWidthPx = screenWidth
        )

        // Right edge stays at screenWidth - rightMargin (= 1044); shrinking pulls left edge rightward.
        assertEquals(screenWidth - rightMargin, wideLeft + wideWidth)
        assertEquals(screenWidth - rightMargin, narrowLeft + narrowWidth)
        assertTrue(narrowLeft > wideLeft)
    }

    @Test
    fun leftAnchoredPillKeepsLeftEdgePinnedWhenWidthShrinksAndExpands() {
        val screenWidth = 1080
        val wideWidth = 240
        val narrowWidth = 140
        val leftMargin = 24

        val wideLeft = VoiceOverlayAnchor.leftEdgeFromParams(
            anchoredRight = false,
            paramX = leftMargin,
            viewWidthPx = wideWidth,
            screenWidthPx = screenWidth
        )
        val narrowLeft = VoiceOverlayAnchor.leftEdgeFromParams(
            anchoredRight = false,
            paramX = leftMargin,
            viewWidthPx = narrowWidth,
            screenWidthPx = screenWidth
        )

        // Left edge stays pinned at leftMargin; shrinking pulls right edge leftward.
        assertEquals(leftMargin, wideLeft)
        assertEquals(leftMargin, narrowLeft)
        assertTrue(narrowLeft + narrowWidth < wideLeft + wideWidth)
    }

    @Test
    fun dragDeltaMovesCorrectDirectionRegardlessOfAnchoredEdge() {
        val screenWidth = 1080
        val width = 200

        // Right-anchored: dragging left (dx = -100) increases distance from right edge.
        val rightParamAfterLeftDrag = VoiceOverlayAnchor.applyDragDeltaX(
            anchoredRight = true,
            paramX = 30,
            dx = -100,
            viewWidthPx = width,
            screenWidthPx = screenWidth
        )
        assertEquals(130, rightParamAfterLeftDrag)
        assertEquals(
            screenWidth - width - 130,
            VoiceOverlayAnchor.leftEdgeFromParams(true, rightParamAfterLeftDrag, width, screenWidth)
        )

        // Dragging past left edge clamps at maxX, then converts cleanly to left-anchored offset = 0.
        val clampedRightParam = VoiceOverlayAnchor.applyDragDeltaX(
            anchoredRight = true,
            paramX = 130,
            dx = -1000,
            viewWidthPx = width,
            screenWidthPx = screenWidth
        )
        val leftX = VoiceOverlayAnchor.leftEdgeFromParams(true, clampedRightParam, width, screenWidth)
        assertEquals(0, leftX)
        assertFalse(VoiceOverlayAnchor.shouldAnchorRight(leftX + width / 2, screenWidth))
        assertEquals(0, VoiceOverlayAnchor.edgeOffsetForSide(false, leftX, width, screenWidth))
    }
}
