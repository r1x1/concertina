package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class PaneGestureTest {
    private fun gesture() = PaneGesture(tapSlop = 8f, swipeDistance = 48f)
    @Test fun horizontalSwipesChooseTheExpectedNeighbour() {
        val g = gesture()
        g.begin(100f, 100f)
        assertEquals(PaneGesture.Result.NEXT, g.finish(30f, 110f))
        g.begin(100f, 100f)
        assertEquals(PaneGesture.Result.PREVIOUS, g.finish(180f, 95f))
    }
    @Test fun paneReleaseUsesDistanceOrAnIntentionalFling() {
        assertEquals(1, paneSwipeStep(-48f, 0f, 48f))
        assertEquals(-1, paneSwipeStep(18f, 1000f, 48f))
        assertEquals(0, paneSwipeStep(-18f, 1000f, 48f))
        assertEquals(0, paneSwipeStep(8f, 1500f, 48f))
        assertEquals(0, paneSwipeStep(30f, 0f, 48f))
        assertEquals(0, paneSwipeStep(-75f, 1200f, 56f))
        assertEquals(1, paneSwipeStep(-75f, 90f, 56f))
        assertEquals(0, paneSwipeStep(116f, -2400f, 108f, deliberate = true))
    }

    @Test fun tapsRemainTapsAndShortDragsDoNotOpenTheKeyboard() {
        val g = gesture()
        g.begin(100f, 100f)
        assertEquals(PaneGesture.Result.TAP, g.finish(103f, 103f))
        g.begin(100f, 100f)
        assertEquals(PaneGesture.Result.NONE, g.finish(120f, 101f))
    }
    @Test fun verticalAndCancelledGesturesNeverSwitchPanes() {
        val g = gesture()
        g.begin(100f, 100f); g.move(110f, 200f)
        assertEquals(PaneGesture.Result.NONE, g.finish(250f, 110f))
        g.begin(100f, 100f)
        assertEquals(PaneGesture.Result.NONE, g.finish(170f, 180f))
        g.begin(100f, 100f); g.cancel()
        assertEquals(PaneGesture.Result.NONE, g.finish(10f, 100f))
        assertEquals(PaneGesture.Result.NONE, g.finish(10f, 100f))
    }
}
