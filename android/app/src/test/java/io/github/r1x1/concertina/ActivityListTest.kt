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
        val unread = activitySections(sources,ActivityFilter.UNREAD,"")
        assertEquals("Farm",unread.single().source.server.label)
        assertEquals(child,unread.single().lines.single().record)
        val failure = activitySections(sources,ActivityFilter.FAILED,"check dev SQL")
        assertEquals(parent.title,failure.single().lines.single().parent)
        assertFalse(failure.single().lines.single().unread)
        assertTrue(activitySections(sources,ActivityFilter.DONE,"").isEmpty())
        assertEquals(1,activitySections(listOf(source.copy(partial=true)),ActivityFilter.DONE,"").size)
    }

    @Test fun notificationsAndActivityRowsTargetTheSamePaneEvenForOlderSavedAlerts() {
        val target = AlertDestination(server, child)
        assertEquals(AlertDestination("s", "https://dev.example", "s", "b"), target)
        assertEquals(target, AlertDestination(server, parent))
        val legacy = target.json().put("key", child.attentionKey).put("version", child.attentionVersion)
        assertEquals(target, AlertDestination.parse(legacy))
    }
}
