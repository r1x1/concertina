package io.github.r1x1.concertina

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class InspectionTest {
    private val server = ServerProfile("s","Dev","https://dev.example")
    private fun data(content: String) = JSONObject().put("status","ok").put("session","moved")
        .put("window","w").put("block","b").put("content",content)
        .put("rows",24).put("columns",80).put("areas",true)

    @Test fun capturesAreBoundToOnePaneAndUseTheCurrentSessionOnRefresh() = runBlocking {
        val view = PaneInspection(server,"session","b")
        view.read { data("first").toString() }
        val output = requireNotNull(view.snapshot)
        assertEquals("moved",output.session)
        view.refresh(CaptureOptions(CaptureScope.RECTANGLE,firstColumn = 2,lastColumn = 3))
        view.read { request ->
            val value = JSONObject(request)
            assertEquals("moved",value.getString("session"))
            assertEquals("rectangle",value.getString("scope"))
            assertEquals(3,value.getInt("lastColumn"))
            data("wrong pane").put("block","other").toString()
        }
        assertSame(output,view.snapshot)
        assertTrue(view.failure.isNotBlank())
        view.refresh()
        view.read { data("full transcript").put("areas",false).toString() }
        assertSame(output,view.snapshot)
        assertTrue(view.failure.isNotBlank())
    }

    @Test fun selectingWhileAWatchRefreshIsPendingFreezesTheReviewedBytes() = runBlocking {
        val view = PaneInspection(server,"session","b")
        view.read { data("first").toString() }
        view.watch(true)
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val reader = launch {
            view.read {
                started.complete(Unit)
                assertTrue(release.await(3,TimeUnit.SECONDS))
                data("newer").toString()
            }
        }
        withTimeout(3_000) { started.await() }
        view.watch(false)
        release.countDown()
        reader.join()
        assertEquals("first",view.snapshot?.raw)
        assertFalse(view.loading)
    }

    @Test fun controlsStayInertAndSelectedLinesPreserveTheOriginalBytes() {
        val input = "first\n\u001b[1m🧪\u001b[0m\r\nlast"
        val output = OutputSnapshot.decode(data(input),"b",CaptureOptions(format = CaptureFormat.VT))
        assertFalse(output.text.source.contains('\u001b'))
        assertEquals(input,output.export(null))
        assertEquals("\u001b[1m🧪\u001b[0m",output.export(LineSelection(2)))
        assertFalse(CaptureOptions(CaptureScope.RECTANGLE,lastRow=25).valid(24,80))
        assertTrue(CaptureOptions(CaptureScope.HISTORY,lastRow=25).valid(24,80))
        assertFalse(CaptureOptions(CaptureScope.HISTORY,firstRow=2,lastRow=1).valid(24,80))
    }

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

    @Test fun notificationsIdentifyOneReportVersionInOnePane() {
        val alert = AlertDestination(server.id,server.endpoint,"s","b","child","one")
        assertTrue(alert.matches(child))
        assertFalse(alert.matches(child.copy(attentionVersion="two")))
        assertFalse(alert.matches(child.copy(block="another")))
        assertFalse(alert.matches(parent))
    }
}
