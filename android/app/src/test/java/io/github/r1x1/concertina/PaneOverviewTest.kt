package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class PaneOverviewTest {
    private val window = WindowItem("w", "Android", listOf(BlockItem("a","Shell"), BlockItem("b","Tests")))
    private val server = ServerProfile("s", "Studio", "ssh://user@studio.local:2222/home/user")
    private val state = AppState(phase="connected", selectedSession="dev", selectedBlock="b",
        directories=mapOf("b" to "/home/user/projects/very/long/path/concertina"),
        serverInfo=RexServerInfo(platform="linux_amd64", apiRevision=24))
    private val activity = ActivityRecord("dev","Mobile","w","Android","b","Tests","id",
        "Build","Checking gestures",ActivityState.WORKING,"",68,"2026-01-01T01:31:00Z",ProgramIdentity.Terminal)

    private fun details(app: AppState = state, record: ActivityRecord? = activity, controlled: Boolean = false): PaneOverview {
        val tab = buildSwipeTabs(listOf(window),app).single()
        return PaneOverview(tab,tab.panes.last(),"Mobile",app,server,paneTileStatus(app,record,"b",0),record,
            ready=app.connected,controlled=controlled)
    }

    @Test fun preservesFullPathAndShowsOnlyTheServerHostAndPort() {
        val result = details(controlled=true)
        assertEquals(2,result.index)
        assertEquals(state.directories["b"],result.directory)
        assertEquals("This device",result.input)
        assertEquals("SSH",result.transport)
        assertEquals("studio.local:2222",result.host)
        assertEquals("Checking gestures",result.message)
        assertEquals(68,result.status.progress)
        assertEquals(java.time.Instant.parse("2026-01-01T01:31:00Z").toEpochMilli(),result.updated)
    }

    @Test fun previewAndPendingPanesDoNotInheritLiveIdentityOrInput() {
        val preview = details(state.copy(phase="preview"))
        assertEquals("Preview",preview.serverName)
        assertEquals("",preview.host)
        assertEquals("",preview.transport)
        assertNull(preview.serverInfo.apiRevision)
        assertEquals("Preview",preview.input)
        assertEquals("Paused", details(state.copy(selectedBlock="a"),controlled=true).input)
        assertEquals("Another device", details(state.copy(otherOwner=true)).input)
        assertEquals("Read-only",details().input)
    }

    @Test fun staleActivityDoesNotExplainANewerProgressReport() {
        val result = details(state.copy(terminalProgress=mapOf("b" to TerminalProgress("set",32))),
            activity.copy(state=ActivityState.DONE))
        assertEquals("Working",result.activityLabel)
        assertEquals("",result.message)
        assertEquals(0L,result.updated)
        assertEquals(32,result.status.progress)
    }

    @Test fun mapUsesLiveGeometrySkipsMinimizedPanesAndHandlesMissingLayouts() {
        val a=PanePlacement("a",0f,0f,1f,1f)
        val b=PanePlacement("b",.2f,.2f,.4f,.4f,floating=true,minimized=true)
        val map=window.copy(layout=listOf(a,b)).overviewMap()
        assertEquals(listOf(a),map.layout)
        assertEquals(listOf("a"),map.blocks.map { it.id })
        assertEquals(listOf("a","b"),window.overviewMap().layout.map {it.id})
        assertEquals(listOf(0f,.5f),window.overviewMap().layout.map {it.x})
    }
}
