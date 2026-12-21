package io.github.r1x1.concertina

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import kotlin.math.abs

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

    private fun longPressMenu(
        row: SemanticsNodeInteraction,
        horizontalFraction: Float = .35f,
        nearTopEdge: Boolean = false,
    ) {
        val rowBounds = row.screenBounds()
        row.performTouchInput { longClick(percentOffset(horizontalFraction, .5f)) }
        val popup = ui.onNode(isPopup()).screenBounds()
        val pressX = rowBounds.left + rowBounds.width() * horizontalFraction
        val pressY = rowBounds.exactCenterY()
        val gap = with(row.fetchSemanticsNode().layoutInfo.density) { 8.dp.toPx() }
        assertTrue("Menu should cover the anchor at x=$pressX, bounds=$popup",
            pressX in (popup.left - gap)..(popup.right + gap))
        if (nearTopEdge) {
            assertTrue("Menu should be below the press near the top edge, bounds=$popup", abs(popup.top - pressY - gap) <= 2f)
        } else {
            assertTrue("Menu should point to y=$pressY, bounds=$popup",
                abs(popup.top - pressY - gap) <= 2f || abs(pressY - popup.bottom - gap) <= 2f)
        }
    }

    @Test fun textRowsKeepHierarchyStatusAndActions() {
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
        ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
            // Leave space for both menu directions inside the safe window.
            Column(Modifier.safeDrawingPadding().padding(top = 16.dp).width(300.dp)) {
                WorkspaceSession(model, SessionTarget(server, session, SessionDetail("", 2, 2)),
                    current = true, expanded = sessionExpanded, preview = false,
                    status = SessionRowStatus(), canCreateTab = true, onNewTab = {}, onReorder = { ordered = "session" },
                    onToggle = { sessionExpanded = !sessionExpanded }, onSelect = {})
                if (sessionExpanded) listOf(tab to window, remote to null).forEach { (group, local) ->
                    WorkspaceTab(group, local, windows, model.activeClient, state, firstPane.id, ready = true, preview = false,
                        badges = ActivityBadges(), activity = emptyMap(),
                        status = tabRowStatus(group, emptyMap(), emptySet(), state.takeIf { local != null }),
                        onOpen = { picked = it.pane.block }, onClose = { closed = it },
                        onCreatePane = model.activeClient::createPane,
                        expanded = if (local == null) true else tabExpanded, onToggle = { tabExpanded = !tabExpanded },
                        onReorderTabs = { ordered = "tab" }, onReorderPanes = { ordered = it },
                        remote = if (local == null) SessionTabActions("other", listOf(session), emptyList(), server) { true } else null)
                }
            }
        } }
        fun label(text: String) = ui.onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(label("Work").left < label("Development").left)
        assertTrue(label("Development").left < label(firstPane.label).left)
        assertTrue(label(firstPane.label).bottom < label("Build logs").top)
        ui.onNode(hasText(firstPane.label) and isSelected()).assertIsDisplayed()
        val shortPaneRow = ui.onNode(hasText(secondPane.label) and hasClickAction()).getUnclippedBoundsInRoot()
        val shortPaneStatus = ui.onNode(
            hasText("Working") and hasAnyAncestor(hasContentDescription("Panes in Development")),
            useUnmergedTree = true,
        ).getUnclippedBoundsInRoot()
        assertEquals((shortPaneRow.right - 4.dp).value, shortPaneStatus.right.value, 1f)
        ui.onNodeWithText("Other tab").assertIsDisplayed()
        val tabSummary = ui.onNode(hasText("Development") and hasText("2 panes") and hasText("Working"))
        tabSummary.assertIsDisplayed()
        assertEquals(label("Development").left, label("2 panes").left)
        assertTrue(label("Development").bottom <= label("2 panes").top)
        for (description in listOf("Session actions for Work", "Tab actions for Development", "Pane actions for Build logs")) {
            ui.onNodeWithContentDescription(description).assertDoesNotExist()
        }

        fun longPress(text: String, horizontalFraction: Float = .35f) =
            longPressMenu(ui.onNode(hasText(text) and hasClickAction()), horizontalFraction)
        longPressMenu(ui.onNode(hasText("Work") and hasClickAction()), nearTopEdge = true)
        ui.onNodeWithText("Reorder sessions").performClick()
        assertEquals("session", ordered)
        longPress("Development")
        ui.onNodeWithText("New pane").assertIsDisplayed().assertHasClickAction()
        ui.onNodeWithText("Reorder tabs").performClick()
        assertEquals("tab", ordered)
        longPress("Build logs", horizontalFraction = .95f)
        ui.onNodeWithText("New pane").assertDoesNotExist()
        ui.onNodeWithText("Reorder panes").performClick()
        assertEquals(secondPane.id, ordered)
        longPress("Build logs")
        ui.onNodeWithText("Close pane").performClick()
        assertEquals(TerminalCloseTarget(session.id, secondPane.id, secondPane.label, false, listOf(secondPane.id), window = window.id), closed)
        longPress("Other tab")
        for (action in listOf("New pane", "Reorder tabs")) ui.onNodeWithText(action).assertDoesNotExist()
        ui.onNodeWithText("Move to session…").assertIsDisplayed()
        ui.onNodeWithText("Close tab").performClick()
        assertEquals("other", closed?.session)
        assertEquals(listOf("remote"), closed?.blocks)
        assertNull(picked)
        ui.onNodeWithText("Build logs").performClick()
        assertEquals(secondPane.id, picked)

        ui.onNodeWithText("Development").performClick()
        assertEquals(firstPane.id, picked)
        ui.onNodeWithText("Build logs").assertIsDisplayed()
        ui.onNodeWithContentDescription("Collapse Development").performClick()
        ui.onNodeWithText("Build logs").assertDoesNotExist()
        tabSummary.assertIsDisplayed()
        ui.onNodeWithText("Other tab").assertIsDisplayed()
        ui.onNodeWithText("Work").performClick()
        ui.onNodeWithText("Other tab").assertDoesNotExist()
    }

    @Test fun tabAddButtonsSplitTheirOwnTabWithoutTogglingIt() {
        val server = ServerProfile.create("Studio", "https://studio.example", "studio")
        val session = SessionItem("work", "Work")
        val first = WindowItem("dev", "Development", listOf(BlockItem("shell", "Shell"), BlockItem("editor", "Editor")))
        val second = WindowItem("build", "Build", listOf(BlockItem("logs", "Build logs")))
        val empty = WindowItem("empty", "Empty", emptyList())
        val windows = listOf(first, second, empty)
        val state = AppState(phase = "connected", selectedSession = session.id, selectedBlock = "editor", windows = windows)
        val anchors = mutableListOf<String>()
        var ready by mutableStateOf(true)
        var preview by mutableStateOf(false)
        var firstExpanded by mutableStateOf(true)
        var secondExpanded by mutableStateOf(false)
        val rows = windows.map { window ->
            val panes = window.blocks.map { block ->
                PaneCatalogTarget(server, session,
                    PaneCatalogEntry(session.id, block.id, block.label, ProgramIdentity.Terminal, "", "", window.id), null)
            }
            BrowserTabGroup(window.id, window.label, panes) to window
        } + (BrowserTabGroup("remote", "Remote", emptyList()) to null)
        ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
            Column(Modifier.width(300.dp)) {
                rows.forEach { (tab, window) ->
                    WorkspaceTab(tab, window, windows, model.activeClient, state, state.selectedBlock, ready, preview,
                        badges = ActivityBadges(), activity = emptyMap(), status = SessionRowStatus(), onOpen = {}, onClose = {},
                        onCreatePane = { anchors.add(it) },
                        expanded = if (window == first) firstExpanded else window == second && secondExpanded,
                        onToggle = {
                            if (window == first) firstExpanded = !firstExpanded
                            if (window == second) secondExpanded = !secondExpanded
                        },
                        onReorderTabs = {}, onReorderPanes = {})
                }
            }
        } }

        val firstAdd = ui.onNodeWithContentDescription("New pane in Development").assertIsDisplayed().assertIsEnabled()
        ui.onNodeWithContentDescription("New pane in Build").assertDoesNotExist()
        val addBounds = firstAdd.getUnclippedBoundsInRoot()
        assertTrue(addBounds.right - addBounds.left >= 47.9.dp)
        assertTrue(addBounds.left >= ui.onNodeWithText("Development").getUnclippedBoundsInRoot().right)
        firstAdd.performTouchInput { click() }
        longPressMenu(ui.onNodeWithText("Build"))
        ui.onNodeWithText("New pane").performClick()
        ui.runOnIdle {
            assertEquals(listOf("editor", "logs"), anchors)
            assertTrue(firstExpanded)
            assertFalse(secondExpanded)
        }
        ui.onNodeWithContentDescription("New pane in Empty").assertDoesNotExist()
        ui.onNodeWithContentDescription("New pane in Remote").assertDoesNotExist()
        ui.onNodeWithText("Build").assertIsDisplayed()
        ui.onNodeWithText("1 pane").assertDoesNotExist()
        ui.onNodeWithContentDescription("Expand Build").assertDoesNotExist()
        ui.onNodeWithText("0 panes").assertDoesNotExist()

        ui.runOnIdle { ready = false }
        firstAdd.assertDoesNotExist()
        ui.runOnIdle { ready = true; preview = true }
        firstAdd.assertDoesNotExist()
    }

    @Test fun paneStatusesKeepTheSameEndInsetWhenTitlesEllipsize() {
        val shortTitle = "Build logs"
        val longTitle = "Build output for the long running infrastructure build"
        val panes = listOf(shortTitle to ActivityState.IDLE, longTitle to ActivityState.DONE)
        var width by mutableStateOf(260.dp)
        ui.setContent {
            ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                Column(Modifier.width(width)) {
                    for ((title, state) in panes) {
                        WorkspacePaneRow(
                            title, ProgramIdentity.Terminal, PaneTileStatus(state, state.label, null, false, 0, null),
                            directory = "~/work", current = false, placement = null, enabled = true, onOpen = {},
                            modifier = Modifier.padding(start = 36.dp),
                        )
                    }
                }
            }
        }

        for (sidebarWidth in listOf(260.dp, 266.dp)) {
            ui.runOnIdle { width = sidebarWidth }
            for ((title, state) in panes) {
                val layouts = mutableListOf<TextLayoutResult>()
                ui.onNodeWithText(title, useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { read -> assertTrue(read(layouts)) }
                assertEquals(title == longTitle, layouts.single().isLineEllipsized(0))
                val rowEnd = ui.onNode(hasText(title) and hasClickAction()).getUnclippedBoundsInRoot().right
                val statusEnd = ui.onNodeWithText(state.label, useUnmergedTree = true)
                    .assertIsDisplayed().getUnclippedBoundsInRoot().right
                assertEquals(4f, (rowEnd - statusEnd).value, 1f)
            }
        }
    }

    @Test fun longSidebarLabelsEllipsizeAndServerActivityShowsItsDot() {
        val server = ServerProfile.create("Studio development server for shared infrastructure builds", "https://studio.example", "studio")
        val session = SessionItem("work", "Development session for the long running infrastructure build")
        val pane = BlockItem("logs", "Build output for the long running infrastructure build")
        val window = WindowItem("build", "Continuous integration for the long running infrastructure build", listOf(pane, BlockItem("shell", "Console")))
        val directory = "~/work/shared/infrastructure/continuous-integration/production/artifacts/build"
        val state = AppState(
            phase = "connected", selectedSession = session.id, selectedBlock = pane.id,
            sessions = listOf(session), windows = listOf(window), directories = mapOf(pane.id to directory),
            workingBlocks = setOf(pane.id), terminalProgress = mapOf(pane.id to TerminalProgress("set", 42)),
            paneCatalog = PaneCatalogSnapshot(emptyList(), false, false),
        )
        var openedSettings = false
        ui.setContent {
            ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                Surface(Modifier.safeDrawingPadding().width(260.dp), color = MaterialTheme.colorScheme.background) {
                    WorkspaceBrowser(
                        model, model.activeClient, state, state.windows, session.id, pane.id, session.label,
                        ready = true, query = "", onQuery = {}, onPane = {}, onOpenCatalog = { false },
                        onSelectSession = { false }, onServers = {}, onPreferences = { openedSettings = true },
                        onForwards = {}, onNewSession = {}, onClose = {},
                        sources = listOf(PaneCatalog.collect(server, state)), targets = listOf(SessionTarget(server, session)),
                        activeServer = server,
                    )
                }
            }
        }

        fun layout(text: String): TextLayoutResult {
            val layouts = mutableListOf<TextLayoutResult>()
            ui.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { read -> assertTrue(read(layouts)) }
            return layouts.single()
        }
        for ((label, size) in listOf(server.label to 15, session.label to 15, window.label to 13, pane.label to 15, directory to 11)) {
            val result = layout(label)
            assertEquals(size.sp, result.layoutInput.style.fontSize)
            assertEquals(1, result.lineCount)
            assertTrue(label, result.isLineEllipsized(0))
        }
        assertEquals(21.sp, layout("Workspace").layoutInput.style.fontSize)
        assertEquals(14.sp, layout("Search workspace").layoutInput.style.fontSize)
        fun addButtonEnd(description: String) = ui.onNodeWithContentDescription(description)
            .assertIsDisplayed().getUnclippedBoundsInRoot().right
        val tabAddEnd = addButtonEnd("New tab in ${session.label}")
        assertEquals(tabAddEnd, addButtonEnd("New session on ${server.label}"))
        assertEquals(tabAddEnd, addButtonEnd("New pane in ${window.label}"))

        val paneTitle = ui.onNodeWithText(pane.label, useUnmergedTree = true)
        val paneTitleBounds = paneTitle.getUnclippedBoundsInRoot()
        val cwd = ui.onNodeWithText(directory, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val paneStatus = "Working · 42%"
        val status = ui.onNode(
            hasText(paneStatus) and hasAnyAncestor(hasContentDescription("Panes in ${window.label}")),
            useUnmergedTree = true,
        )
        val statusBounds = status.getUnclippedBoundsInRoot()
        assertEquals(paneTitleBounds.left, cwd.left)
        assertEquals((cwd.top + cwd.bottom).value, (statusBounds.top + statusBounds.bottom).value, 1f)
        assertTrue(cwd.right < statusBounds.left)
        val statusLayouts = mutableListOf<TextLayoutResult>()
        status.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { read -> assertTrue(read(statusLayouts)) }
        assertFalse(statusLayouts.single().isLineEllipsized(0))
        val serverRow = ui.onNode(hasText(server.label) and hasClickAction())
        val serverBounds = serverRow.getUnclippedBoundsInRoot()
        val activity = ui.onNodeWithText("Working", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val pixels = serverRow.captureToImage().toPixelMap()
        val dotX = ((activity.left - serverBounds.left - 9.dp) / (serverBounds.right - serverBounds.left) * pixels.width).toInt()
        val dotY = (((activity.top + activity.bottom) / 2 - serverBounds.top) / (serverBounds.bottom - serverBounds.top) * pixels.height).toInt()
        assertTrue(pixels[dotX, dotY].luminance() > pixels[0, 0].luminance() + 0.05f)

        longPressMenu(ui.onNodeWithText("Workspace"), nearTopEdge = true)
        androidx.test.espresso.Espresso.pressBack()

        val refresh = ui.onNodeWithContentDescription("Refresh workspace").getUnclippedBoundsInRoot()
        val workspaceMenu = ui.onNodeWithContentDescription("Workspace menu").assertIsDisplayed()
        assertTrue(workspaceMenu.getUnclippedBoundsInRoot().left >= refresh.right)
        workspaceMenu.performClick()
        ui.onNodeWithText("Servers").assertIsDisplayed()
        ui.onNodeWithText("Port forwarding").assertIsDisplayed()
        ui.onNodeWithText("Settings").performClick()
        ui.runOnIdle { assertTrue(openedSettings) }
    }
}
