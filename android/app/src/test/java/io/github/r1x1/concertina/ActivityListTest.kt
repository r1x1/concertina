package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class ActivityListTest {
    private val server = ServerProfile("s","Dev","https://dev.example")
    private val parent = ActivityRecord("s","Checkout","w","CI","b","Tests","", "Check database",
        "", ActivityState.WORKING,"",null,"",ProgramIdentity.Terminal,"key","one")
    private val child = parent.copy(id = "sql",title = "Query failed",state = ActivityState.ERROR,attentionKey = "child")

    @Test fun filteredChildrenKeepContextAndUnreadStateIsIsolatedByServer() {
        val reports = listOf(parent,child,child)
        val source = ActivitySource(server,true,false,"",false,reports,setOf(child.key))
        val other = source.copy(server = server.copy(id="two",label="Farm"),seen=emptySet())
        val sources = listOf(source,other)
        val unread = activityGroups(sources,ActivityFilter.UNREAD,"").single()
        assertEquals("Farm",unread.lines.single().server.label)
        assertEquals(child,unread.lines.single().record)
        val failure = activityGroups(sources,ActivityFilter.ALL,"failed dev SQL").single().lines.single()
        assertEquals(parent.title,failure.parent)
        assertFalse(failure.unread)
        assertTrue(activityGroups(sources,ActivityFilter.ALL,"finished").isEmpty())
    }

    @Test fun urgentTasksComeFirstWhicheverServerTheyAreOn() {
        fun task(id: String, state: ActivityState, minute: Int) = parent.copy(block = id,title = id,state = state,
            updated = "2026-01-01T00:0$minute:00Z")
        val first = ActivitySource(server,true,false,"",false,listOf(
            task("done",ActivityState.DONE,9),task("build",ActivityState.WORKING,8)))
        val asked = task("asked",ActivityState.BLOCKED,2)
        val second = ActivitySource(server.copy(id = "lab",label = "Lab"),true,false,"",false,listOf(
            task("broken",ActivityState.ERROR,1),task("newest",ActivityState.BLOCKED,5),asked,task("older",ActivityState.BLOCKED,1)),
            seen = setOf(task("newest",ActivityState.BLOCKED,5).key))
        val groups = activityGroups(listOf(first,second),ActivityFilter.ALL,"")
        assertEquals(listOf(ActivityState.BLOCKED,ActivityState.ERROR,ActivityState.WORKING,ActivityState.DONE),groups.map { it.state })
        assertEquals(listOf("asked","older","newest"),groups.first().lines.map { it.record.title })
        assertEquals(asked,groups.first().lines.first().record)
    }

    @Test fun serverProblemsAreReportedOnceEach() {
        val source = ActivitySource(server,true,false,"",false,listOf(parent))
        assertNull(activityProblem(source))
        assertEquals("Some tasks may be missing.",activityProblem(source.copy(partial = true)))
        assertEquals("Connection interrupted. Updates may be out of date.",activityProblem(source.copy(connected = false,partial = true)))
    }

    @Test fun notificationsAndActivityRowsTargetTheSamePaneEvenForOlderSavedAlerts() {
        val target = AlertDestination(server, child)
        assertEquals(AlertDestination("s", "https://dev.example", "s", "b"), target)
        assertEquals(target, AlertDestination(server, parent))
        val legacy = target.json().put("key", child.attentionKey).put("version", child.attentionVersion)
        assertEquals(target, AlertDestination.parse(legacy))
    }
}
