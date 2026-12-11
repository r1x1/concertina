package io.github.r1x1.concertina

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class WorkspaceSidebarTest {
    @get:Rule val ui = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val preferences = "workspace-sidebar-${System.nanoTime()}"
    private val store = ViewModelStore()
    private lateinit var model: RexModel

    @Before fun createModel() {
        ui.runOnUiThread { model = RexModel(app, preferences); store.put("sidebar", model) }
    }

    @After fun clearModel() {
        ui.runOnUiThread { store.clear(); app.deleteSharedPreferences(preferences) }
    }

    @Test fun textRowsKeepHierarchyStatusAndExistingActionsWithoutSamplingPreviews() {
        val server = ServerProfile.create("Studio", "https://studio.example", "studio")
        val session = SessionItem("work", "Work")
        val firstPane = BlockItem("shell", "Local shell")
        val secondPane = BlockItem("build", "Build logs")
        val window = WindowItem("dev", "Development", listOf(firstPane, secondPane))
        val windows = listOf(window, WindowItem("docs", "Documentation", emptyList()))
        val state = AppState(phase = "connected", selectedSession = session.id, selectedBlock = firstPane.id,
            sessions = listOf(session), windows = windows, workingBlocks = setOf(secondPane.id))
        val panes = window.blocks.map { block ->
            PaneCatalogTarget(server, session,
                PaneCatalogEntry(session.id, block.id, block.label, ProgramIdentity.Terminal, "", "~/work", window.id), null)
        }
        val tab = BrowserTabGroup(window.id, window.label, panes)
        val remote = BrowserTabGroup("remote", "Other tab", listOf(panes[0].copy(pane = panes[0].pane.copy(block = "remote", label = "Remote shell"))))
        var sessionExpanded by mutableStateOf(true)
        var tabExpanded by mutableStateOf(true)
        var picked: String? = null
        var ordered: String? = null
        var closed: TerminalCloseTarget? = null
        var sampled = false
        ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
            Column(Modifier.width(300.dp)) {
                WorkspaceSession(model, SessionTarget(server, session, SessionDetail("", 2, 2)),
                    current = true, expanded = sessionExpanded, hasBody = sessionExpanded, preview = false,
                    status = SessionRowStatus(), canCreateTab = true, onNewTab = {}, onReorder = { ordered = "session" },
                    onToggle = { sessionExpanded = !sessionExpanded }, onSelect = {}, sidebar = true)
                if (sessionExpanded) listOf(tab to window, remote to null).forEach { (group, local) ->
                    WorkspaceTab(group, local, windows, model.activeClient, state, firstPane.id, ready = true, preview = false,
                        badges = ActivityBadges(), activity = emptyMap(), query = "", sampling = true,
                        catalogThumbnail = { sampled = true; null }, onVisible = { if (it != null) sampled = true },
                        onOpen = { picked = it.pane.block }, onClose = { closed = it },
                        expanded = if (local == null) true else tabExpanded, onToggle = { tabExpanded = !tabExpanded },
                        onReorderTabs = { ordered = "tab" }, onReorderPanes = { ordered = it }, sidebar = true)
                }
            }
        } }
        fun label(text: String) = ui.onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(label("Work").left < label("Development").left)
        assertTrue(label("Development").left < label(firstPane.label).left)
        assertTrue(label(firstPane.label).bottom < label("Build logs").top)
        ui.onNode(hasText(firstPane.label) and isSelected()).assertIsDisplayed()
        ui.onNodeWithText("Working").assertIsDisplayed()
        ui.onNodeWithText("Remote shell").assertIsDisplayed()
        for (description in listOf("Session actions for Work", "Tab actions for Development", "Pane actions for Build logs")) {
            val action = ui.onNodeWithContentDescription(description).getUnclippedBoundsInRoot()
            assertTrue(action.right - action.left >= 47.9.dp)
        }

        ui.onNodeWithContentDescription("Session actions for Work").performClick()
        ui.onNodeWithText("Reorder sessions").performClick()
        assertEquals("session", ordered)
        ui.onNodeWithContentDescription("Tab actions for Development").performClick()
        ui.onNodeWithText("Reorder tabs").performClick()
        assertEquals("tab", ordered)
        ui.onNodeWithContentDescription("Pane actions for Build logs").performClick()
        ui.onNodeWithText("Reorder panes").performClick()
        assertEquals(secondPane.id, ordered)
        ui.onNodeWithContentDescription("Pane actions for Build logs").performClick()
        ui.onNodeWithText("Close pane").performClick()
        assertEquals(TerminalCloseTarget(session.id, secondPane.id, secondPane.label, false, listOf(secondPane.id)), closed)
        assertNull(picked)
        ui.onNodeWithText("Build logs").performClick()
        assertEquals(secondPane.id, picked)

        ui.onNodeWithText("Development").performClick()
        ui.onNodeWithText("Build logs").assertDoesNotExist()
        ui.onNodeWithText("Remote shell").assertIsDisplayed()
        ui.onNodeWithText("Work").performClick()
        ui.onNodeWithText("Remote shell").assertDoesNotExist()
        ui.runOnIdle { assertFalse(sampled) }
    }
}
