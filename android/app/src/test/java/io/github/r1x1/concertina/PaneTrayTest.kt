package io.github.r1x1.concertina

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

class PaneTrayTest {
    @Test fun thumbnailsSkipTabsWithOnlyTheirHeadingOrBottomPaddingInView() {
        val strip=WorkspaceStrip(top=48,height=100,panes=emptyList())
        assertFalse(strip.intersects(tabOffset=152,viewportStart=0,viewportEnd=200))
        assertTrue(strip.intersects(tabOffset=151,viewportStart=0,viewportEnd=200))
        assertTrue(strip.intersects(tabOffset=-147,viewportStart=0,viewportEnd=200))
        assertFalse(strip.intersects(tabOffset=-148,viewportStart=0,viewportEnd=200))
    }

    @Test fun liveWorkAndApprovalProduceConsistentTileLabelsAndProgress() {
        val done=ActivityRecord.parse(JSONObject("""{"session":"s","block":"p","state":"done"}"""))!!
        val working=paneTileStatus(AppState(workingBlocks=setOf("p")),done,"p",0)
        assertEquals(ActivityState.WORKING,working.state)
        assertEquals("Working",working.label)
        assertTrue(working.busy)
        val report=TerminalProgress("set",15)
        val paused=done.copy(state=ActivityState.BLOCKED,kind="permission")
        val approval=paneTileStatus(AppState(terminalProgress=mapOf("p" to report)),paused,"p",1)
        assertEquals("Approval",approval.label)
        assertNull(approval.progress)
        assertFalse(approval.busy)
    }

    @Test fun scrollingReplacesUnfinishedRequestsAndCompletingABatchFetchesRemainingTiles() = runBlocking {
        val ids=(1..12).map {"p$it"}
        val visible=MutableStateFlow(ids.take(10))
        val cached=MutableStateFlow(emptySet<String>())
        val requests=Channel<List<String>>(Channel.UNLIMITED)
        val job=launch {prefetchTrayPreviews(visible,cached,"",emptySet(),ids.toSet()) {requests.trySend(it)}}
        try {
            withTimeout(5_000) {
                assertEquals(ids.take(8),requests.receive())
                visible.value=ids.drop(2)
                val replacement=ids.drop(2).take(8)
                assertEquals(replacement,requests.receive())
                cached.value=replacement.toSet()
                assertEquals(ids.takeLast(2),requests.receive())
            }
        } finally {job.cancelAndJoin()}
    }

    @Test fun closingATabRequiresTheSamePanesThatTheUserReviewed() {
        val panes=listOf(BlockItem("a","First"),BlockItem("b","Second"))
        val target=TerminalCloseTarget("s","tab","Work",true,panes.map { it.id })
        fun state(blocks: List<BlockItem>)=AppState(selectedSession="s",windows=listOf(WindowItem("tab","Work",blocks)))
        assertTrue(target.matches(state(panes.reversed())))
        assertFalse(target.matches(state(panes + BlockItem("c","New pane"))))
        assertFalse(target.matches(state(panes.take(1))))
        assertFalse(target.matches(state(panes).copy(selectedSession="different")))
        assertFalse(target.copy(id="gone",tab=false).matches(state(panes)))
    }
    @Test fun previewRequestsContainOnlyUncachedVisibleEligiblePanes() {
        assertEquals(listOf("b"),trayPreviewRequests(
            visible=listOf("active","cached","minimized","requested","stale","b","b"),
            active="active",cached=setOf("cached"),minimized=setOf("minimized"),requested=setOf("requested"),
            eligible=setOf("active","cached","minimized","requested","b")))
    }

    @Test fun previewRequestsAreBoundedToEightInViewportOrder() {
        val visible=(1..14).map {"pane-$it"}
        assertEquals(visible.take(8),trayPreviewRequests(visible,"",emptySet(),emptySet()))
    }

    @Test fun previewRequestsNeverFetchTheFocusedOrMinimizedPaneEvenWithoutAFrame() {
        assertEquals(listOf("plain"),trayPreviewRequests(
            listOf("focused","floating","plain"),"focused",emptySet(),setOf("floating")))
    }

    @Test fun workspaceHeaderAndSessionCountLabelsUseProperPluralization() {
        assertEquals("Offline preview", workspaceHeaderSummary(preview = true, serverCount = 1, sessionCount = 1, paneCount = 1))
        assertEquals("No sessions yet", workspaceHeaderSummary(preview = false, serverCount = 1, sessionCount = 0, paneCount = 0))
        assertEquals("1 session · 1 pane", workspaceHeaderSummary(preview = false, serverCount = 1, sessionCount = 1, paneCount = 1))
        assertEquals("2 sessions · 5 panes", workspaceHeaderSummary(preview = false, serverCount = 1, sessionCount = 2, paneCount = 5))
        assertEquals("2 servers · 3 sessions", workspaceHeaderSummary(preview = false, serverCount = 2, sessionCount = 3, paneCount = 9))
        assertEquals("1 tab · 1 pane", sessionCountLabel(SessionDetail("", 1, 1)))
        assertEquals("3 tabs · 7 panes", sessionCountLabel(SessionDetail("", 3, 7)))
    }

    @Test fun sessionRowStatusSummarizesWorkingProgressAndUnreadUpdates() {
        val working = ActivityRecord.parse(JSONObject("""{"session":"s","block":"a","state":"working"}"""))!!
        val running = sessionRowStatus(listOf(working), emptySet())
        assertTrue(running.busy)
        assertEquals("Working", running.label)
        assertNull(running.progress)

        val percent = ActivityRecord.parse(JSONObject("""{"session":"s","block":"a","state":"working","progress":42}"""))!!
        val determinate = sessionRowStatus(listOf(percent), emptySet())
        assertFalse(determinate.busy)
        assertEquals(42, determinate.progress)
        assertEquals("Working · 42%", determinate.label)

        val blocked = ActivityRecord.parse(JSONObject("""{"session":"s","block":"b","state":"blocked","kind":"permission"}"""))!!
        val unread = sessionRowStatus(listOf(working, blocked), emptySet())
        assertEquals(1, unread.unread)
        assertEquals("1 unread update", unread.label)
    }
}
