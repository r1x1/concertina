package io.github.r1x1.concertina

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PaneCatalogTest {
    private val server=ServerProfile("a","Build host","https://build.example")
    private val other=ServerProfile("b","Other host","https://other.example")
    private val sessions=listOf(SessionItem("dev","Development"),SessionItem("ops","Operations"),SessionItem("new","Empty session"))
    private val snapshot=PaneCatalogSnapshot.parse(JSONObject("""{
        "tabs":[{"session":"ops","id":"w","label":"Releases"},{"session":"ops","id":"empty","label":"Archive"},
                {"session":"dev","id":"old","label":"Retired"}],
        "items":[{"session":"ops","tab":"w","block":"p","label":"Run deploy","programs":["git"],"title":"Edit manifest","directory":"/work/kube"},
                 {"session":"dev","tab":"old","block":"p","label":"Old pane","programs":["bash"]}]
    }"""))
    private val state=AppState(phase="connected",sessions=sessions,selectedSession="dev",
        windows=listOf(WindowItem("w","Terminal",listOf(BlockItem("p","Live pane")))),paneCatalog=snapshot)

    @Test fun blankQueryKeepsOrderedEmptyTabsAndSessionsAndLiveMembershipWins() {
        val source=PaneCatalog.collect(server,state)
        val bySession=PaneCatalog.groups(listOf(source),sessions.map {SessionTarget(server,it)}," ").single().sessions
        assertEquals(sessions,bySession.map {it.target.session})
        assertEquals("Live pane",bySession.first().tabs.single().label)
        assertEquals("Live pane",bySession.first().tabs.single().panes.single().pane.label)
        assertEquals(listOf("w","empty"),bySession[1].tabs.map {it.id})
        assertEquals(SessionDetail("",2,1),bySession[1].target.detail)
        assertTrue(bySession[1].tabs.last().panes.isEmpty())
        assertTrue(bySession.last().tabs.isEmpty())
    }

    @Test fun missingTabNamesStayEmptyForRenameInLocalAndOtherSessions() {
        val state = AppState.parse("""{"windows":[{"id":"w","label":null},{"id":"v"}]}""")
        assertEquals(listOf("", ""), state.windows.map { it.label })
        val catalog = PaneCatalogSnapshot.parse(JSONObject("""{"tabs":[{"session":"ops","id":"w","label":null}]}"""))
        assertEquals("", catalog.tabs.single().label)
    }

    @Test fun remoteTabMenuKeepsTheRexLabelSeparateFromTheDisplayedTask() {
        for (name in listOf("", "Window 89abcdef", "Tab A", "Window Feed")) {
            val catalog = snapshot.copy(
                tabs = listOf(PaneCatalogTab("ops", "w", name)),
                items = listOf(snapshot.items.first().copy(label = "")),
            )
            val source = PaneCatalog.collect(server, state.copy(paneCatalog = catalog))
            val target = SessionTarget(server, sessions[1])
            val tab = PaneCatalog.groups(listOf(source), listOf(target), "manifest")
                .single().sessions.single().tabs.single()
            assertEquals(name, tab.menuWindow().label)
            val title = if (name == "" || name == "Window 89abcdef") "Edit manifest" else name
            assertEquals(title, tab.label)
            assertEquals(title, source.pendingTerminal("ops", "p")?.title)
            assertEquals(title, catalog.swipeTabs("ops").single().label)
        }
    }

    @Test fun pendingIdentityIsScopedToTheTargetSessionAndHonorsTabNames() {
        val source = PaneCatalog.collect(server, state)
        assertEquals("Live pane", source.pendingTerminal("dev", "p")?.title)
        val destination = source.pendingTerminal("ops", "p")!!
        assertEquals("Releases", destination.title)
        assertEquals("/work/kube", destination.directory)
        assertEquals(ProgramKind.GIT, destination.program.kind)
        assertNull(source.pendingTerminal("new", "p"))
    }

    @Test fun tabSelectionUsesFullMembershipAndSkipsMinimizedHistory() {
        val window = WindowItem("w", "Shell", listOf(BlockItem("a", "Logs"), BlockItem("b", "Editor")))
        val source = PaneCatalog.collect(server, state.copy(windows = listOf(window)))
        fun tab(query: String) = PaneCatalog.groups(listOf(source), listOf(SessionTarget(server, sessions.first())), query)
            .single().sessions.single().tabs.single()
        val full = tab("")
        assertEquals("Tab 1", tab("Logs").label)
        assertEquals("b", full.openTarget(null, "b")?.pane?.block)
        assertEquals("a", full.openTarget("a", "b")?.pane?.block)
        assertEquals("a", full.openTarget(null, "closed")?.pane?.block)
        val hidden = full.panes.last()
        val minimized = full.copy(panes = listOf(full.panes.first(), hidden.copy(pane = hidden.pane.copy(minimized = true))))
        assertEquals("a", minimized.openTarget(null, "b")?.pane?.block)
    }

    @Test fun searchUsesEachHierarchyLevelAndKeepsExactTargetsAcrossHosts() {
        val sources=listOf(PaneCatalog.collect(server,state),PaneCatalog.collect(other,state))
        val targets=SessionCatalog.collect(listOf(server,other),mapOf("a" to state,"b" to state))
        fun result(query: String)=PaneCatalog.groups(sources,targets,query)
        assertEquals(sessions.size,result("build.example").single().sessions.size)
        assertEquals(listOf("w","empty"),result("BUILD operations").single().sessions.single().tabs.map {it.id})
        for(query in listOf("release","deploy","manifest","git","Git","/work/kub","other operations","build operations git")) {
            val matches=result(query).flatMap {s->s.sessions.flatMap {session->session.tabs.flatMap {it.panes}}}
            assertTrue(matches.isNotEmpty())
            assertTrue(matches.all {it.session.id=="ops" && it.pane.block=="p" && it.pane.tab=="w"})
            assertEquals(matches.size,matches.distinctBy {it.key}.size)
        }
        assertEquals("a",result("build operations git").single().server.id)
        assertTrue(result("missing").isEmpty())
    }

    @Test fun oldCatalogWithoutTabMembershipStillOpensTheExactPane() {
        val legacy=PaneCatalogSnapshot.parse(JSONObject("""{"items":[{"session":"ops","block":"p","label":"Legacy"}]}"""))
        val source=PaneCatalog.collect(server,state.copy(paneCatalog=legacy))
        val target=SessionTarget(server,sessions[1])
        val tab=PaneCatalog.groups(listOf(source),listOf(target),"legacy").single().sessions.single().tabs.single()
        assertEquals("",tab.id)
        assertEquals("ops" to "p",tab.panes.single().let {it.session.id to it.pane.block})
    }

    @Test fun reopeningSeedsOnlySameConnectionPanesAndDropsEndedSessions() {
        val before=PaneCatalog.collect(server,state)
        val pending=state.copy(paneCatalog=null)
        val restored=PaneCatalog.collect(server,pending,before)
        assertEquals(before,restored)
        val noOps=pending.copy(sessions=sessions.filterNot {it.id=="ops"})
        assertTrue(PaneCatalog.collect(server,noOps,before).tabs.none {it.session=="ops"})
        for(changed in listOf(PaneCatalog.collect(server,pending.copy(connectionEpoch=2),before),
            PaneCatalog.collect(server.copy(endpoint="https://elsewhere.example"),pending,before))) {
            assertTrue(changed.loading)
            assertTrue(changed.panes.none {it.session.id=="ops"})
        }
        val renamed=pending.copy(windows=listOf(WindowItem("renamed","Live",listOf(BlockItem("other","Replacement")))))
        val updated=PaneCatalog.collect(server,renamed,before)
        assertEquals("renamed",updated.tabs.single {it.session=="dev"}.id)
        assertEquals("other",updated.panes.single {it.session.id=="dev"}.pane.block)
    }
}
