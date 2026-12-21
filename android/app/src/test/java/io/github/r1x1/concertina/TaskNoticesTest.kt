package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class TaskNoticesTest {
    private val server = ServerProfile("lab","Lab","https://lab.example")
    private val codex = ProgramIdentity.resolve(listOf("codex"))
    private fun report(block: String = "b", state: ActivityState = ActivityState.BLOCKED, version: String = "1", kind: String = "question") =
        ActivityRecord("s","Database","w","Migrations",block,"","","Review schema change","Apply it?",state,kind,null,"",codex,"key-$block",version)
    private fun source(vararg items: ActivityRecord, seen: Set<String> = emptySet(), partial: Boolean = false) =
        listOf(ActivitySource(server,true,false,"",partial,items.toList(),seen))
    private val scanned = setOf("lab")
    private fun TaskNotices.report(items: List<ActivitySource>, onScreen: WatchedPanes? = null, quiet: Boolean = false) =
        update(items,scanned,onScreen,quiet)

    @Test fun backlogStaysQuietAndEachNewRequestIsAnnouncedOnce() {
        val notices = TaskNotices()
        notices.update(source(),emptySet(),null,false)
        notices.report(source(report("old")))
        assertTrue(notices.waiting.isEmpty())
        notices.report(source(report("old"),report("new")))
        assertEquals(listOf("new"),notices.waiting.map { it.record.block })
        notices.clear()
        notices.report(source(report("old"),report("new")))
        assertTrue(notices.waiting.isEmpty())
        notices.report(source(report("old"),report("new",version = "2")))
        assertEquals("2",notices.waiting.single().record.attentionVersion)
    }

    @Test fun answeredSeenAndVisibleReportsDisappear() {
        val notices = TaskNotices().apply { report(source()) }
        notices.report(source(report("a"),report("b")))
        assertEquals(2,notices.waiting.size)
        notices.report(source(report("a"),report("b"),seen = setOf(report("a").key)))
        assertEquals(listOf("b"),notices.waiting.map { it.record.block })
        notices.report(source(report("a"),report("b",ActivityState.WORKING)))
        assertTrue(notices.waiting.isEmpty())
        val watched = WatchedPanes("lab",server.endpoint,"s","c",setOf("c"))
        notices.report(source(report("c")),onScreen = watched)
        notices.report(source(report("c")))
        assertTrue(notices.waiting.isEmpty())
    }

    @Test fun finishedTasksCountWithoutInterrupting() {
        val notices = TaskNotices().apply { report(source()) }
        val items = source(report("a",ActivityState.DONE),report("b",ActivityState.ERROR),report("c",ActivityState.WORKING))
        notices.report(items)
        assertEquals(listOf("b"),notices.waiting.map { it.record.block })
        assertEquals(OtherTasks(2,ActivityState.ERROR),otherTasks(items,null))
        val watched = WatchedPanes("lab",server.endpoint,"s","b",setOf("b"))
        assertEquals(OtherTasks(1,ActivityState.DONE),otherTasks(items,watched))
        assertEquals(OtherTasks(),otherTasks(items.map { it.copy(connected = false) },null))
    }

    @Test fun reportsMissedByAPartialScanAreNotRepeated() {
        val notices = TaskNotices().apply { report(source()) }
        notices.report(source(report("a")))
        notices.clear()
        notices.report(source(partial = true))
        notices.report(source(report("a")))
        assertTrue(notices.waiting.isEmpty())
    }

    @Test fun reportsShownInActivityAreNotAnnouncedAfterwards() {
        val notices = TaskNotices().apply { report(source()) }
        notices.report(source(report("a")),quiet = true)
        notices.report(source(report("a")))
        assertTrue(notices.waiting.isEmpty())
    }

    @Test fun wordingFollowsTheReportAndNeverInfersIt() {
        val asked = WaitingTask(server,report())
        assertEquals("Codex has a question",asked.title)
        assertEquals("Review schema change · Lab",asked.detail)
        assertEquals("Codex needs you",WaitingTask(server,report(kind = "")).title)
        assertEquals("Codex needs approval",WaitingTask(server,report(kind = "permission")).title)
        val shell = WaitingTask(server,report(state = ActivityState.ERROR).copy(program = ProgramIdentity.Terminal,title = "Nightly backup"))
        assertEquals("Nightly backup failed",shell.title)
        assertEquals("Lab",shell.detail)
    }
}
