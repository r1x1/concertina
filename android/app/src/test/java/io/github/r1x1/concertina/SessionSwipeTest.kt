package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class SessionSwipeTest {
    private val sessions = listOf(SessionItem("s1", "Studio"), SessionItem("s2", "Empty"), SessionItem("s3", "Tasks"))
    private fun pane(session: String, tab: String, block: String, minimized: Boolean = false) =
        PaneCatalogEntry(session, block, block, ProgramIdentity.Terminal, "", "", tab, minimized)
    private val catalog = PaneCatalogSnapshot(
        items = listOf(pane("s1", "a", "shared"), pane("s1", "b", "tail"),
            pane("s2", "idle", "hidden", minimized = true), pane("s3", "z", "end"),
            pane("s3", "c", "min", minimized = true), pane("s3", "c", "shared"), pane("s3", "c", "build")),
        partial = false, error = false,
        tabs = listOf(PaneCatalogTab("s1", "a", "First"), PaneCatalogTab("s1", "b", "Second"),
            PaneCatalogTab("s3", "c", "Tasks"), PaneCatalogTab("s3", "z", "Logs")),
    )

    @Test fun boundaryUsesSessionTabAndPaneOrderAndSkipsHiddenPanes() {
        val ahead = adjacentSessionPane(sessions, "s1", catalog, 1)!!
        assertEquals(SwipeSession("s3", "Tasks", 2, 3), ahead.session)
        assertEquals("c", ahead.tab.id)
        assertEquals("shared", ahead.pane.id)
        assertEquals(2, ahead.tab.totalTabs)
        assertEquals(0, ahead.paneIndexInTab)
        val previous = adjacentSessionPane(sessions, "s3", catalog, -1)!!
        assertEquals("s1", previous.session?.id)
        assertEquals("b", previous.tab.id)
        assertEquals("tail", previous.pane.id)
        assertTrue(previous.crossesSession)
    }

    @Test fun sessionBoundaryRestoresTheDestinationTabsVisibleFocus() {
        fun target(focus: String) = adjacentSessionPane(sessions, "s1", catalog, 1) { session, tab ->
            assertEquals("s3" to "c", session to tab)
            focus
        }
        assertEquals("build", target("build")?.pane?.id)
        assertEquals("shared", target("min")?.pane?.id)
    }

    @Test fun beforeAttachmentTheNextSwipeStartsInTheRequestedSession() {
        val pending = adjacentSessionPane(sessions, "s1", catalog, 1)!!
        val tabs = catalog.swipeTabs(pending.session!!.id)
        assertEquals(pending.tab, tabs.first())
        assertEquals(listOf("shared", "build"), tabs.first().panes.map { it.id })
        assertEquals("end", resolveSwipeNeighbor(tabs, pending.pane.id, 1)?.pane?.id)
        assertEquals("build", resolveSwipeNeighbor(tabs, "end", -1) { "build" }?.pane?.id)
        assertNull(resolveSwipeNeighbor(tabs, pending.pane.id, -1))
        assertTrue(catalog.swipeTabs("s2").isEmpty())
    }

    @Test fun pendingHeaderUsesTheDestinationEvenWhenThePaneIdIsReused() {
        val entries = catalog.items.map {
            if (it.session == "s3" && it.block == "shared") it.copy(label = "Build", directory = "~/mobile") else it
        }
        val target = adjacentSessionPane(sessions, "s1", catalog.copy(items = entries), 1)!!
        assertEquals("Build", target.pane.title)
        assertEquals("~/mobile", target.pane.directory)
    }

    @Test fun missingOrPartialTopologyNeverGuessesOrWraps() {
        assertNull(adjacentSessionPane(sessions, "s3", catalog, 1))
        assertNull(adjacentSessionPane(sessions, "s1", catalog, -1))
        assertNull(adjacentSessionPane(sessions, "removed", catalog, 1))
        assertNull(adjacentSessionPane(sessions, "s1", null, 1))
        assertNull(adjacentSessionPane(sessions, "s1", catalog.copy(partial = true), 1))
        assertNull(adjacentSessionPane(sessions, "s1", catalog, 0))
    }

    @Test fun rearrangedSessionsUseTheirCurrentPosition() {
        val reordered = listOf(sessions.last(), sessions.first())
        assertEquals(SwipeSession("s3", "Tasks", 0, 2), swipeSessionPosition(reordered, "s3"))
        assertEquals("tail", adjacentSessionPane(reordered.reversed(), "s3", catalog, -1)?.pane?.id)
        assertEquals("shared", adjacentSessionPane(reordered, "s3", catalog, 1)?.pane?.id)
    }
}
