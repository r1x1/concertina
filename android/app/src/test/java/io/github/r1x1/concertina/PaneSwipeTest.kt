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
        assertEquals(-54f, tabSwipeVisualOffset(-108f, 390f, 108f, .50f), .01f)
        assertEquals(-59.28f, tabSwipeVisualOffset(-76f, 390f, 76f), .01f)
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

    @Test fun singleTabSwipesLinearlyBetweenPanesWithoutCycling() {
        val tabs = listOf(tab("w1", "Code", 0, 1, "a", "b", "c"))

        assertNull(resolveSwipeNeighbor(tabs, "a", -1))
        val ab = resolveSwipeNeighbor(tabs, "a", 1)!!
        assertEquals("b", ab.pane.id)
        assertFalse(ab.crossesTab)
        assertEquals(1, ab.paneIndexInTab)

        val ba = resolveSwipeNeighbor(tabs, "b", -1)!!
        assertEquals("a", ba.pane.id)
        assertFalse(ba.crossesTab)

        val bc = resolveSwipeNeighbor(tabs, "b", 1)!!
        assertEquals("c", bc.pane.id)
        assertFalse(bc.crossesTab)

        assertNull(resolveSwipeNeighbor(tabs, "c", 1))
        val cb = resolveSwipeNeighbor(tabs, "c", -1)!!
        assertEquals("b", cb.pane.id)
        assertFalse(cb.crossesTab)
    }

    @Test fun multiTabCrossesTabBoundariesLinearlyAndStopsAtSessionEnds() {
        val tabs = listOf(
            tab("w1", "Code", 0, 3, "a", "b"),
            tab("w2", "Server", 1, 3, "c"),
            tab("w3", "Tests", 2, 3, "d", "e"),
        )

        // Start of first tab does not cycle to last tab.
        assertNull(resolveSwipeNeighbor(tabs, "a", -1))

        // Within first tab -> pane transition.
        val aToB = resolveSwipeNeighbor(tabs, "a", 1)!!
        assertEquals("b", aToB.pane.id)
        assertEquals("Code", aToB.tab.label)
        assertFalse(aToB.crossesTab)

        // Last pane of Tab 1 -> first pane of Tab 2 (cross-tab).
        val bToC = resolveSwipeNeighbor(tabs, "b", 1)!!
        assertEquals("c", bToC.pane.id)
        assertEquals("Server", bToC.tab.label)
        assertEquals(0, bToC.paneIndexInTab)
        assertTrue(bToC.crossesTab)

        // Single-pane Tab 2 -> forward into first pane of Tab 3, backward into last pane of Tab 1.
        val cToD = resolveSwipeNeighbor(tabs, "c", 1)!!
        assertEquals("d", cToD.pane.id)
        assertEquals("Tests", cToD.tab.label)
        assertEquals(0, cToD.paneIndexInTab)
        assertTrue(cToD.crossesTab)

        val cToB = resolveSwipeNeighbor(tabs, "c", -1)!!
        assertEquals("b", cToB.pane.id)
        assertEquals("Code", cToB.tab.label)
        assertEquals(1, cToB.paneIndexInTab)
        assertTrue(cToB.crossesTab)

        // First pane of Tab 3 -> backward into Tab 2, forward into second pane of Tab 3.
        val dToC = resolveSwipeNeighbor(tabs, "d", -1)!!
        assertEquals("c", dToC.pane.id)
        assertTrue(dToC.crossesTab)

        val dToE = resolveSwipeNeighbor(tabs, "d", 1)!!
        assertEquals("e", dToE.pane.id)
        assertFalse(dToE.crossesTab)

        // End of last tab does not cycle to first tab.
        assertNull(resolveSwipeNeighbor(tabs, "e", 1))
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

    @Test fun pullbackLiftAndVisualOffsetAreSmoothAndBounded() {
        assertEquals(0f, tabPullbackLift(0f, 400f), 0.001f)
        assertEquals(1f, tabPullbackLift(-200f, 400f), 0.001f)
        assertEquals(1f, tabPullbackLift(200f, 400f), 0.001f)
        assertEquals(0f, tabPullbackLift(-400f, 400f), 0.001f)
        assertEquals(0f, tabPullbackLift(400f, 400f), 0.001f)

        val damped = tabSwipeVisualOffset(-50f, 400f, 76f)
        assertTrue("Pre-threshold drag should feel slightly weighted", damped > -50f && damped < -30f)
        assertEquals(-400f, tabSwipeVisualOffset(-600f, 400f, 76f), 0.001f)
        assertEquals(400f, tabSwipeVisualOffset(600f, 400f, 76f), 0.001f)
    }
}
