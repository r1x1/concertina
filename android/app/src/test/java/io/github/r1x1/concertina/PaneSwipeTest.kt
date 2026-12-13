package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class PaneSwipeTest {
    private fun tab(id: String, label: String, index: Int, total: Int, vararg panes: String) =
        SwipeTab(
            id = id,
            label = label,
            index = index,
            totalTabs = total,
            panes = panes.map { SwipePane(it, it, ProgramIdentity.Terminal) },
        )

    @Test fun sessionEdgeRequiresDistanceAndUsesStrongerResistance() {
        assertEquals(1, paneSwipeStep(-44f, -8_000f, 76f))
        assertEquals(0, paneSwipeStep(-107f, -8_000f, 108f, deliberate = true))
        assertEquals(1, paneSwipeStep(-108f, 0f, 108f, deliberate = true))
        assertEquals(-1, paneSwipeStep(108f, 0f, 108f, deliberate = true))
        assertEquals(-54f, swipeOffset(-108f, 390f, 108f, true), .01f)
        assertEquals(-56f, swipeOffset(-56f, 390f, 56f, false), .01f)
    }

    @Test fun destinationPreviewNeverReusesAnEqualBlockIdFromAnotherSession() {
        val source = TerminalScreen(1, 1, null, null, 0, 0, emptyList())
        val destination = source.copy(background = 1)
        val frames = mapOf("shared" to source, catalogThumbnailKey("destination", "shared") to destination)
        assertSame(source, swipePreviewFrame(frames, "source", "shared", "source"))
        assertSame(destination, swipePreviewFrame(frames, "destination", "shared", "source"))
        assertSame(destination, swipePreviewFrame(frames, "destination", "shared", "destination", scopedOnly = true))
        assertNull(swipePreviewFrame(frames, "unknown", "shared", "source"))
        assertNull(swipePreviewFrame(frames, "source", "shared", "source", scopedOnly = true))
    }

    @Test fun sessionReleaseKeepsTheArmedDestinationForCommitValidation() {
        val targetTab = tab("target-tab", "Operations", 0, 1, "pane")
        val shown = SwipeNeighbor(targetTab.panes.single(), targetTab, 0, crossesTab = true,
            session = SwipeSession("shown", "Maintenance", 1, 3), crossesSession = true, sessionStep = 1)
        val reordered = shown.copy(session = SwipeSession("new", "Upcoming", 1, 3))
        assertSame(shown, releasedSwipeNeighbor(shown, 1, true, reordered, 1))
        assertNull(releasedSwipeNeighbor(shown, 1, false, reordered, 1))
        assertNull(releasedSwipeNeighbor(null, 0, false, reordered, 1))
        assertNull(releasedSwipeNeighbor(shown, 1, true, reordered, -1))
    }

    @Test fun switchTracksKeepExactSmallPositionsAndBoundLargeCounts() {
        assertEquals(PaneSwitchTrack(1, 0), paneSwitchTrack(0, 1))
        assertEquals(PaneSwitchTrack(7, 6), paneSwitchTrack(6, 7))
        assertEquals(PaneSwitchTrack(7, 0, after = true), paneSwitchTrack(0, 25))
        assertEquals(PaneSwitchTrack(7, 3, before = true, after = true), paneSwitchTrack(12, 25))
        assertEquals(PaneSwitchTrack(7, 6, before = true), paneSwitchTrack(24, 25))
        assertEquals(0f, paneSwitchTrack(0, 1000).fraction!!, .001f)
        assertEquals(.5f, paneSwitchTrack(500, 1001).fraction!!, .001f)
        assertEquals(1f, paneSwitchTrack(1000, 1001).fraction!!, .001f)
    }

    @Test fun swipesSkipSiblingPanesAndRestoreTabFocusInBothDirections() {
        val code = tab("w1", "Code", 0, 3, "a", "b")
        val server = tab("w2", "Server", 1, 3, "c")
        val tests = tab("w3", "Tests", 2, 3, "d", "e")
        val tabs = listOf(code, server, tests)
        val history = mapOf("w1" to "b", "w3" to "e")
        fun step(from: String, direction: Int) = resolveSwipeNeighbor(tabs, from, direction, history::get)
        assertNull(step("b", -1))
        assertEquals(SwipeNeighbor(server.panes.single(), server, 0, true), step("a", 1))
        assertEquals("c", step("b", 1)?.pane?.id)
        assertEquals(SwipeNeighbor(code.panes[1], code, 1, true), step("c", -1))
        assertEquals(SwipeNeighbor(tests.panes[1], tests, 1, true), step("c", 1))
        assertEquals("c", step("e", -1)?.pane?.id)
        assertNull(step("d", 1))
        assertEquals("a", resolveSwipeNeighbor(tabs, "c", -1) { "gone" }?.pane?.id)
        assertNull(resolveSwipeNeighbor(listOf(code), "a", 1))
    }

    @Test fun buildSwipeTabsSkipsEmptyTabsAndUsesDefaultNumberedLabels() {
        val windows = listOf(
            WindowItem("w1", "window-1234abcd", listOf(BlockItem("a", "Shell"))),
            WindowItem(
                "w2",
                "Hidden",
                listOf(BlockItem("m", "Minimized")),
                layout = listOf(PanePlacement("m", 0f, 0f, 1f, 1f, floating = true, minimized = true)),
            ),
            WindowItem("w3", "Logs", listOf(BlockItem("b", "Build"), BlockItem("c", "App"))),
        )
        val built = buildSwipeTabs(windows, AppState())
        assertEquals(2, built.size)
        assertEquals("Tab 1", built[0].label)
        assertEquals(0, built[0].index)
        assertEquals(2, built[0].totalTabs)
        assertEquals("Logs", built[1].label)
        assertEquals(1, built[1].index)
        assertEquals(2, built[1].totalTabs)
        assertEquals(listOf("b", "c"), built[1].panes.map { it.id })

        val across = resolveSwipeNeighbor(built, "a", 1)!!
        assertEquals("b", across.pane.id)
        assertTrue(across.crossesTab)
    }

    @Test fun onlySessionMotionPullsBackAndItReturnsToFullSize() {
        assertEquals(0f, sessionLift(0f), .001f)
        assertEquals(1f, sessionLift(.25f), .001f)
        assertEquals(0f, sessionLift(1f), .001f)
        assertEquals(0f, swipeOffset(-50f, 0f, 56f, false), .001f)
        assertEquals(-400f, swipeOffset(-600f, 400f, 56f, false), .001f)
        assertEquals(400f, swipeOffset(600f, 400f, 108f, true), .001f)
        assertTrue(edgePull(10000f, 28f) in 0f..28f)
        assertEquals(-edgePull(50f, 28f), edgePull(-50f, 28f), .001f)
    }

    @Test fun landingShortensForMomentumAndRemainingTravel() {
        fun duration(px: Float, speed: Float = 0f, session: Boolean = false) =
            swipeLanding(px, 400f, speed, session, false).millis
        assertEquals(210, duration(400f))
        assertEquals(320, duration(400f, session = true))
        assertTrue(duration(60f) < duration(360f))
        assertTrue(duration(-360f, -7000f) < duration(-360f))
        assertEquals(duration(300f), duration(300f, -7000f))
        assertEquals(0, duration(0f))
    }
}
