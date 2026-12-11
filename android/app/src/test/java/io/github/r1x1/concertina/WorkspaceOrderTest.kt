package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class WorkspaceOrderTest {
    private val server = ServerProfile("server", "Server", "https://workspace.example")
    private val otherServer = ServerProfile("elsewhere", "Elsewhere", "https://elsewhere.example")
    private val work = SessionItem("work", "Work")
    private val ops = SessionItem("ops", "Ops")
    private val state = AppState(phase = "connected", sessions = listOf(work, ops), selectedSession = work.id,
        windows = listOf(
            WindowItem("shell", "Shell", listOf(BlockItem("main", "Main"))),
            WindowItem("tasks", "Tasks", listOf(BlockItem("logs", "Logs"), BlockItem("build", "Build shell"))),
        ))
    private val sources = listOf(PaneCatalog.collect(server, state), PaneCatalog.collect(otherServer, state))
    private val targets = SessionCatalog.collect(listOf(server, otherServer), mapOf(server.id to state, otherServer.id to state))
    private val all = PaneCatalog.groups(sources, targets, "")
    private val search = PaneCatalog.groups(sources, targets, "Build shell")

    private fun reverse(parent: WorkspaceOrderParent): BrowserServerGroup {
        val order = requireNotNull(parent.resolve(all))
        return order.reveal(search, order.idsByKey.keys.reversed()).also { groups ->
            assertEquals(search[1], groups[1])
        }.first()
    }

    @Test fun sessionsRevealAllSiblingsAndCarryTheirTabs() {
        val result = reverse(WorkspaceOrderParent(server))
        assertEquals(all.first().sessions.reversed(), result.sessions)
    }

    @Test fun tabsRevealOnlyTheirSiblingsAndCarryTheirPanes() {
        val result = reverse(WorkspaceOrderParent(server, work.id))
        assertEquals(listOf(work), result.sessions.map { it.target.session })
        assertEquals(all.first().sessions.first().tabs.reversed(), result.sessions.single().tabs)
    }

    @Test fun panesRevealOnlyTheirSiblings() {
        val result = reverse(WorkspaceOrderParent(server, work.id, "tasks"))
        val tab = result.sessions.single().tabs.single()
        assertEquals("tasks", tab.id)
        assertEquals(listOf("build", "logs"), tab.panes.map { it.pane.block })
        assertEquals("build", search.first().sessions.single().tabs.single().panes.single().pane.block)
    }

    @Test fun missingParentsAndReplacedEndpointsHaveNoReorderGroup() {
        assertNull(WorkspaceOrderParent(server, ops.id, "tasks").resolve(all))
        assertNull(WorkspaceOrderParent(server, "missing").resolve(all))
        assertNull(WorkspaceOrderParent(server.copy(endpoint = otherServer.endpoint)).resolve(all))
    }
}
