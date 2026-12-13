package io.github.r1x1.concertina

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class WorkspacePersistenceTest {
    private val context=InstrumentationRegistry.getInstrumentation().targetContext
    private val tabs=listOf(WindowItem("editor","Editor",listOf(BlockItem("a","Shell"),BlockItem("b","Vim"))),WindowItem("logs","Logs",listOf(BlockItem("c","Logs"))))
    private fun state(session: String="s",block: String="a")=AppState(phase="connected",sessions=listOf(SessionItem("s","Session"),SessionItem("other","Other")),selectedSession=session,selectedBlock=block,windows=tabs)

    @Test fun reopeningOnlyUsesTheFocusedSessionOnTheSameServer() {
        val name = "workspace-recovery-${System.nanoTime()}"
        val prefs = context.getSharedPreferences(name, 0)
        try {
            val original = SavedWorkspace(prefs, "https://mac")
            original.remember("s", tabs, "a")
            original.rememberLabel("Atlas")
            original.focused = true
            val restored = SavedWorkspace(prefs, "https://mac")
            assertTrue(restored.focused)
            assertEquals("Atlas", restored.label)
            assertFalse(SavedWorkspace(prefs, "https://linux").focused)
            restored.selectSession("other")
            assertEquals("", restored.label)
            restored.rememberLabel("Build")
            restored.forgetSession("other")
            assertEquals("", SavedWorkspace(prefs, "https://mac").label)
            assertEquals("", SavedWorkspace(prefs, "https://mac").session)
        } finally { context.deleteSharedPreferences(name) }
    }

    @Test fun outlineChoicesFollowStableIdsAndForgetOnlyTheirOwnEndpoint() {
        val name = "workspace-outline-${System.nanoTime()}"
        val prefs = context.getSharedPreferences(name, 0)
        try {
            val profile = ServerProfile.create("Mac", "https://mac", "mac")
            val keys = WorkspaceOutlineKeys(profile)
            val renamed = WorkspaceOutlineKeys(profile.copy(label = "Work"))
            val other = WorkspaceOutlineKeys(profile.copy(endpoint = profile.endpoint + "/other"))
            val preview = WorkspaceOutlineKeys(profile, preview = true)
            val original = SavedWorkspaceOutline(prefs)
            original.setExpanded(keys.server, true)
            original.setExpanded(keys.session("s"), false)
            original.setExpanded(keys.tab("s", "t"), true)
            original.setExpanded(other.tab("s", "t"), false)
            val restored = SavedWorkspaceOutline(prefs)
            assertTrue(restored.expanded(renamed.server, false))
            assertFalse(restored.expanded(renamed.session("s"), true))
            assertTrue(restored.expanded(renamed.tab("s", "t"), false))
            assertFalse(restored.expanded(preview.tab("s", "t"), false))
            restored.forget(profile)
            val afterForget = SavedWorkspaceOutline(prefs)
            assertFalse(afterForget.expanded(keys.server, false))
            assertTrue(afterForget.expanded(keys.session("s"), true))
            assertFalse(afterForget.expanded(keys.tab("s", "t"), false))
            assertFalse(afterForget.expanded(other.tab("s", "t"), true))
        } finally { context.deleteSharedPreferences(name) }
    }

    @Test fun manualSessionOrderSurvivesRefreshAndRecreationOnItsOwnServer() {
        val name = "workspace-order-${System.nanoTime()}"
        val prefs = context.getSharedPreferences(name, 0)
        try {
            val sessions = state().sessions
            val order = SavedSessionOrder(prefs, "https://mac")
            assertEquals(sessions.reversed(), order.move(sessions, "other", "s"))
            assertNull(order.move(sessions, "s", "deleted"))
            assertEquals(sessions.reversed(), SavedSessionOrder(prefs, "https://mac").stabilize(sessions, true))
            assertEquals(sessions, SavedSessionOrder(prefs, "https://linux").stabilize(sessions, true))
        } finally { context.deleteSharedPreferences(name) }
    }

    @Test fun displayFramesReuseWorkspaceChromeUntilMetadataChanges() {
        val name="workspace-chrome-${System.nanoTime()}"
        try {
            val presenter=SavedWorkspacePresentation(context.getSharedPreferences(name,0),"https://mac")
            val raw=state()
            val first=presenter.chrome(raw)
            val frame=TerminalScreen(1,1,null,null,-1,0,emptyList())
            val output=raw.copy(revision=42,screen=frame,previewFrames=mapOf("c" to frame))
            assertSame(first,presenter.chrome(output))
            val updated=presenter.chrome(output.copy(titles=mapOf("a" to "Editor")))
            assertEquals("Editor",updated.titles["a"])
            assertNull(updated.screen)
            assertTrue(updated.previewFrames.isEmpty())
        } finally {context.deleteSharedPreferences(name)}
    }
    @Test fun recreationRestoresLastTabAndPaneIndependentlyForEachServer() {
        val name="workspace-history-${System.nanoTime()}"
        val prefs=context.getSharedPreferences(name,0)
        try {
            val mac=SavedWorkspace(prefs,"https://mac")
            mac.remember("s",tabs,"b");mac.remember("s",tabs,"c")
            val linux=SavedWorkspace(prefs,"https://linux");linux.remember("s",tabs,"a")
            assertTrue(prefs.edit().commit())
            assertTrue(File(context.applicationInfo.dataDir,"shared_prefs/$name.xml").readText().contains("workspace_navigation:"))
            val restored=SavedWorkspace(prefs,"https://mac")
            assertEquals(WorkspaceTarget("s","c"),restored.target(state()))
            assertEquals("b",restored.navigation.pane("s",tabs[0]))
            assertNull(SavedWorkspace(prefs,"https://linux").target(state()))
            assertEquals("c",restored.navigation.pane("s",tabs))
        } finally {context.deleteSharedPreferences(name)}
    }
    @Test fun pendingNavigationIsDurableAndServerDefaultCannotOverwriteItDuringPlanning() {
        val name="workspace-pending-${System.nanoTime()}";val prefs=context.getSharedPreferences(name,0)
        try {
            val saved=SavedWorkspace(prefs,"https://mac");saved.remember("s",tabs,"a")
            saved.request("other","b")
            val raw=prefs.getString("workspace_navigation:https://mac",null)
            val recreated=SavedWorkspace(prefs,"https://mac")
            assertEquals(WorkspaceTarget("other"),recreated.target(state()))
            assertEquals(WorkspaceTarget("other","b"),recreated.target(state(session="other")))
            assertEquals(raw,prefs.getString("workspace_navigation:https://mac",null))
            assertEquals("other",recreated.session)
        } finally {context.deleteSharedPreferences(name)}
    }
    @Test fun missingSavedPaneFallsBackAndTheFallbackIsSavedForNextTime() {
        val name="workspace-closed-${System.nanoTime()}";val prefs=context.getSharedPreferences(name,0)
        try {
            SavedWorkspace(prefs,"https://mac").remember("s",tabs,"b")
            val recreated=SavedWorkspace(prefs,"https://mac")
            val current=state(block="").copy(windows=listOf(tabs[1]))
            assertEquals(WorkspaceTarget("s","c"),recreated.target(current))
            recreated.remember("s",current.windows,"c")
            assertNull(SavedWorkspace(prefs,"https://mac").target(current.copy(selectedBlock="c")))
        } finally {context.deleteSharedPreferences(name)}
    }
}
