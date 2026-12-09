package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class SessionCatalogTest {
    private val linux=ServerProfile.create("Linux","https://linux","a")
    private val mac=ServerProfile.create("Mac","https://mac","b")
    @Test fun sessionsKeepTheirServerOrderAndDistinctKeys() {
        val targets=SessionCatalog.collect(listOf(linux,mac),mapOf(
            "a" to AppState(phase="connected",sessions=listOf(SessionItem("1","first"),SessionItem("2","second"))),
            "b" to AppState(phase="connected",sessions=listOf(SessionItem("1","other host")))))
        assertEquals(listOf("first","second","other host"),targets.map {it.session.label})
        assertEquals(3,targets.map {it.key}.toSet().size)
        assertEquals("b",targets[targets.indexOfFirst {it.session.id=="2"}+1].server.id)
        assertNotEquals(sessionKey("a","bc"),sessionKey("ab","c"))
    }
    @Test fun disconnectedHostsAreExcluded() {
        val targets=SessionCatalog.collect(listOf(linux,mac),mapOf(
            "a" to AppState(phase="paused",sessions=listOf(SessionItem("old","stale"))),
            "b" to AppState(phase="connected",sessions=listOf(SessionItem("1","shell")))))
        assertEquals(listOf("b"),targets.map {it.server.id})
    }
    @Test fun workspaceIncludesOfflineProfilesAndRejectsCatalogsForReplacedEndpoints() {
        val old = linux.copy(endpoint = "https://previous")
        val stale = SessionTarget(old, SessionItem("same", "Old session"))
        val catalog = mergeWorkspaceCatalog(mac, AppState(phase = "connected"), emptyList(), "", "", false,
            listOf(PaneCatalogSource(old, emptyList(), false, false)), listOf(stale), listOf(linux, mac))
        val groups = PaneCatalog.groups(catalog.first, catalog.second, "")
        assertEquals(listOf(linux, mac), groups.map { it.server })
        assertTrue(groups.first().sessions.isEmpty())
        assertTrue(PaneCatalog.groups(catalog.first, catalog.second, "Old session").isEmpty())
    }
    @Test fun attachmentAndCountsAreTakenFromTheCorrectHost() {
        val targets=SessionCatalog.collect(listOf(linux,mac),mapOf(
            "a" to AppState(phase="connected",sessions=listOf(SessionItem("same","Linux")),selectedSession="same",windows=listOf(WindowItem("w","tab",listOf(BlockItem("p","shell"))))),
            "b" to AppState(phase="connected",sessions=listOf(SessionItem("same","Mac")),sessionDetails=mapOf("same" to SessionDetail("on laptop",3,4)))))
        assertEquals(SessionDetail("this device",1,1),targets[0].detail)
        assertEquals(SessionDetail("on laptop",3,4),targets[1].detail)
    }

    @Test fun stabilizeSessionOrderPreventsReorderingAndAppendsNewSessions() {
        val alpha = SessionItem("a", "Alpha")
        val beta = SessionItem("b", "Beta")
        val gamma = SessionItem("c", "Gamma")
        val (initial, saved1) = stabilizeSessionOrder(emptyList(), listOf(alpha, beta, gamma))
        assertEquals(listOf("a", "b", "c"), initial.map { it.id })

        // Even if the server later returns sessions in MRU order and renames Beta, existing slots stay fixed.
        val betaRenamed = beta.copy(label = "Zebra")
        val (shuffled, saved2) = stabilizeSessionOrder(saved1, listOf(gamma, betaRenamed, alpha))
        assertEquals(listOf("a", "b", "c"), shuffled.map { it.id })
        assertEquals("Zebra", shuffled[1].label)

        // New sessions append at the end and closed sessions drop out cleanly.
        val delta = SessionItem("d", "Delta")
        val (updated, saved3) = stabilizeSessionOrder(saved2, listOf(delta, gamma, alpha))
        assertEquals(listOf("a", "c", "d"), updated.map { it.id })
        assertEquals(listOf("a", "c", "d"), SavedSessionOrder.decode(SavedSessionOrder.encode(saved3)))
        assertEquals(emptyList<String>(), SavedSessionOrder.decode("not-json"))
    }

    @Test fun mergeWorkspaceCatalogKeepsStableSessionAndServerOrderWhenSelectionChanges() {
        val s1 = SessionItem("s1", "Alpha")
        val s2 = SessionItem("s2", "Beta")
        val s3 = SessionItem("s3", "Gamma")
        val macSession = SessionItem("m1", "Mac work")
        val windows = listOf(WindowItem("w", "Tab", listOf(BlockItem("p", "Shell"))))
        val linuxState = AppState(
            phase = "connected",
            sessions = listOf(s1, s2, s3),
            selectedSession = "s3",
            selectedBlock = "p",
            windows = windows,
        )
        val macState = AppState(
            phase = "connected",
            sessions = listOf(macSession),
            selectedSession = "m1",
            selectedBlock = "p",
            windows = windows,
        )
        val targets = SessionCatalog.collect(listOf(linux, mac), mapOf("a" to linuxState, "b" to macState))
        val sources = listOf(PaneCatalog.collect(linux, linuxState), PaneCatalog.collect(mac, macState))

        // Selecting the 3rd session on Linux must keep [s1, s2, s3] order.
        val (linuxFirstSources, linuxFirstTargets) = mergeWorkspaceCatalog(
            server = linux,
            state = linuxState,
            windows = windows,
            currentId = "s3",
            sessionLabel = "Gamma",
            preview = false,
            sources = sources,
            targets = targets,
            serverOrder = listOf(linux, mac),
        )
        val linuxGroups = PaneCatalog.groups(linuxFirstSources, linuxFirstTargets, "")
        assertEquals(listOf("a", "b"), linuxGroups.map { it.server.id })
        assertEquals(listOf("s1", "s2", "s3"), linuxGroups.first().sessions.map { it.target.session.id })

        // Switching the active server to Mac (2nd server) must keep [linux, mac] server order.
        val (macActiveSources, macActiveTargets) = mergeWorkspaceCatalog(
            server = mac,
            state = macState,
            windows = windows,
            currentId = "m1",
            sessionLabel = "Mac work",
            preview = false,
            sources = sources,
            targets = targets,
            serverOrder = listOf(linux, mac),
        )
        val macGroups = PaneCatalog.groups(macActiveSources, macActiveTargets, "")
        assertEquals(listOf("a", "b"), macGroups.map { it.server.id })
        assertEquals(listOf("s1", "s2", "s3"), macGroups.first().sessions.map { it.target.session.id })
    }
}
