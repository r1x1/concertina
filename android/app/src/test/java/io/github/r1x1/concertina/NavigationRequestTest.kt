package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class NavigationRequestTest {
    private val emptyScreen = TerminalScreen(80, 24, null, null, -1, 0xff000000.toInt(), emptyList())
    @Test fun anEarlierTabReplyCannotClearTheLatestTap() {
        val pending = NavigationRequest(block = "latest")
        val oldReply = AppState(phase = "connected", selectedBlock = "earlier", screen = emptyScreen)
        assertEquals(pending, pending.acknowledge(oldReply))
        assertFalse(pending.acknowledge(oldReply.copy(selectedBlock = "latest")).pending)
    }
    @Test fun inputWaitsForTheNewSnapshotRatherThanOnlyTheBlockId() {
        val pending = NavigationRequest(block = "target")
        val loading = AppState(phase = "connected", selectedBlock = "target")
        assertTrue(pending.acknowledge(loading).pending)
        assertFalse(pending.acknowledge(loading.copy(screen = emptyScreen)).pending)
    }
    @Test fun sessionRepliesAndErrorsResolveOnlyTheRelevantIntent() {
        val pending = NavigationRequest(session = "new")
        val prior = AppState(phase = "connected", selectedSession = "old")
        assertEquals(pending, pending.acknowledge(prior.copy(revision = 3)))
        assertFalse(pending.acknowledge(prior.copy(selectedSession = "new")).pending)
        assertFalse(pending.acknowledge(prior.copy(error = "session closed")).pending)
        assertFalse(pending.acknowledge(AppState()).pending)
    }
    @Test fun aMatchingBlockIdInTheSourceSessionCannotAcknowledgeTheDestination() {
        val request = NavigationRequest(session = "tools", block = "shell", id = 4)
        val old = AppState(phase = "connected", selectedSession = "studio", selectedBlock = "shell", screen = emptyScreen, navigationId = 4)
        assertEquals(request, request.acknowledge(old))
        val switching = request.acknowledge(old.copy(selectedSession = "tools", screen = null))
        assertEquals("shell", switching.block)
        assertFalse(switching.acknowledge(old.copy(selectedSession = "tools")).pending)
    }

    @Test fun returningToTheOriginalTabWaitsForItsOwnAcknowledgement() {
        val request = NavigationRequest(block = "original", id = 3)
        val old = AppState(phase = "connected", selectedBlock = "original", screen = emptyScreen, navigationId = 1)
        assertTrue(request.acknowledge(old).pending)
        assertTrue(request.acknowledge(old.copy(selectedBlock = "middle", navigationId = 2)).pending)
        assertFalse(request.acknowledge(old.copy(navigationId = 3)).pending)
    }

    @Test fun aPaneThatClosesBeforeItsFirstFrameReleasesThePendingSelection() {
        val request = NavigationRequest(session = "work", block = "shell", id = 7)
        val other = WindowItem("tab", "Tab", listOf(BlockItem("other", "Other")))
        val next = AppState(phase = "connected", navigationId = 7, selectedSession = "work",
            selectedBlock = "other", windows = listOf(other))
        assertTrue(request.acknowledge(next.copy(navigationId = 6)).pending)
        assertTrue(request.acknowledge(next.copy(selectedSession = "source")).pending)
        assertTrue(request.acknowledge(next.copy(phase = "reconnecting")).pending)
        assertTrue(request.acknowledge(next.copy(windows = listOf(other.copy(
            blocks = other.blocks + BlockItem("shell", "Shell"))))).pending)
        assertFalse(request.acknowledge(next).pending)
        val opening = request.acknowledge(next.copy(selectedBlock = "shell"))
        assertTrue(opening.pending)
        assertFalse(opening.acknowledge(next.copy(selectedBlock = "", windows = emptyList())).pending)
    }

}
