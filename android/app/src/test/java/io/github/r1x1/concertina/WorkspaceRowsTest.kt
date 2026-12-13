package io.github.r1x1.concertina

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

class WorkspaceRowsTest {
    @Test fun liveWorkAndApprovalProduceConsistentPaneLabelsAndProgress() {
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

    @Test fun terminalCloseUsesTheFullTabEvenWithMinimizedPanes() {
        val solo = WindowItem("w", "Code", listOf(BlockItem("a", "Editor")))
        val split = solo.copy(blocks = solo.blocks + BlockItem("b", "Build"),
            layout = listOf(PanePlacement("b", 0f, 0f, 1f, 1f, floating = true, minimized = true)))
        val close = solo.terminalCloseTarget("s", "a", "Code", "Editor")
        assertEquals(TerminalCloseTarget("s", "w", "Code", true, listOf("a")), close)
        assertFalse(close.matches(AppState(selectedSession = "s", windows = listOf(split))))
        assertEquals(TerminalCloseTarget("s", "a", "Editor", false, listOf("a")),
            split.terminalCloseTarget("s", "a", "Code", "Editor"))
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
    @Test fun workspaceHeaderAndSessionCountLabelsUseProperPluralization() {
        assertEquals("Offline preview", workspaceHeaderSummary(preview = true, serverCount = 1, sessionCount = 1, tabCount = 1))
        assertEquals("No sessions yet", workspaceHeaderSummary(preview = false, serverCount = 1, sessionCount = 0, tabCount = 0))
        assertEquals("1 session · 1 tab", workspaceHeaderSummary(preview = false, serverCount = 1, sessionCount = 1, tabCount = 1))
        assertEquals("2 sessions · 5 tabs", workspaceHeaderSummary(preview = false, serverCount = 1, sessionCount = 2, tabCount = 5))
        assertEquals("2 servers · 3 sessions", workspaceHeaderSummary(preview = false, serverCount = 2, sessionCount = 3, tabCount = 9))
        assertEquals("1 tab", sessionCountLabel(SessionDetail("", 1, 1)))
        assertEquals("3 tabs", sessionCountLabel(SessionDetail("", 3, 7)))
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

    @Test fun tabStatusCombinesCatalogRecordsAndLiveActivityForItsOwnPanes() {
        val server = ServerProfile.create("Studio", "https://studio.example", "studio")
        val session = SessionItem("s", "Work")
        fun pane(block: String) = PaneCatalogTarget(server, session,
            PaneCatalogEntry(session.id, block, block, ProgramIdentity.Terminal, "", "", "new-tab"), null)
        val tab = BrowserTabGroup("new-tab", "Build", listOf(pane("a"), pane("b")))
        val working = ActivityRecord.parse(JSONObject("""{"session":"s","window":"old-tab","block":"a","state":"working"}"""))!!
        val blocked = ActivityRecord.parse(JSONObject("""{"session":"s","window":"new-tab","block":"c","state":"blocked"}"""))!!
        val records = listOf(working, blocked).groupBy { it.block }
        val live = AppState(workingBlocks = setOf("a", "b", "c"))

        val running = tabRowStatus(tab, records, emptySet(), live)
        assertEquals("2 working", running.label)
        assertTrue(running.busy)
        assertEquals(0, running.unread)
        assertEquals("Working", tabRowStatus(tab, records, emptySet(), local = null).label)

        val completion = working.copy(block = "b", state = ActivityState.DONE)
        val updates = records + ("b" to listOf(completion))
        assertEquals("1 unread update", tabRowStatus(tab, updates, emptySet(), live).label)
        assertEquals("2 working", tabRowStatus(tab, updates, setOf(completion.key), live).label)

        val progress = AppState(terminalProgress = mapOf("b" to TerminalProgress("set", 42)))
        val determinate = tabRowStatus(tab, emptyMap(), emptySet(), progress)
        assertEquals("Working · 42%", determinate.label)
        assertEquals(42, determinate.progress)
    }
}
