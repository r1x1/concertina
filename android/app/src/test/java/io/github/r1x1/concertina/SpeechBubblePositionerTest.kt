package io.github.r1x1.concertina

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechBubblePositionerTest {
    @Test fun opensBelowANearTopTriggerAndPointsBackFromTheWindowEdge() {
        var body = IntRect.Zero
        val positioner = SpeechBubblePositioner(edge = 8, tail = 8) { body = it }

        val position = positioner.calculatePosition(
            IntRect(340, 20, 380, 60), IntSize(392, 640), LayoutDirection.Ltr, IntSize(256, 200),
        )

        assertEquals(IntOffset(128, 68), position)
        assertEquals(232f, positioner.tip)
        assertFalse(positioner.above)
        assertEquals(IntRect(128, 76, 384, 268), body)
    }

    @Test fun reportsTheSpaceOnTheLargerSideForScrollingContent() {
        val positioner = SpeechBubblePositioner(edge = 8, tail = 8) {}
        val anchor = IntRect(100, 310, 140, 350)
        val window = IntSize(392, 480)
        positioner.calculatePosition(anchor, window, LayoutDirection.Ltr, IntSize(256, 460))

        val fittedHeight = requireNotNull(positioner.availableHeight)
        val position = positioner.calculatePosition(anchor, window, LayoutDirection.Ltr, IntSize(256, fittedHeight))

        assertEquals(294, fittedHeight)
        assertTrue(positioner.above)
        assertEquals(IntOffset(8, 8), position)
    }
}
