package io.github.r1x1.concertina

import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class WorkspaceFocusTest {
    @get:Rule val ui = createComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
    private val preferences = "workspace-focus-${System.nanoTime()}"
    private val store = ViewModelStore()
    private lateinit var model: RexModel
    private val studio = ServerProfile.create("Studio", "https://studio.example", "studio")
    private val build = ServerProfile.create("Build server", "https://build.example", "build")
    private val work = SessionItem("work", "Concertina")
    private val deploy = SessionItem("deploy", "Deployments")
    private val windows = listOf(
        WindowItem("editor", "Editor", listOf(BlockItem("review", "Code review"), BlockItem("lint", "Lint logs"))),
        WindowItem("shell", "Commands", listOf(BlockItem("shell-pane", "Shell prompt"))),
    )
    private val state = AppState(phase = "connected", sessions = listOf(work), selectedSession = work.id,
        selectedBlock = "review", windows = windows, paneCatalog = PaneCatalogSnapshot(emptyList(), false, false))
    private val local = PaneCatalog.collect(studio, state)
    private val remotePanes = listOf(
        PaneCatalogTarget(build, deploy, PaneCatalogEntry(deploy.id, "build-log", "Build log", ProgramIdentity.Terminal,
            "", "~/build", "build-tab"), null),
        PaneCatalogTarget(build, deploy, PaneCatalogEntry(deploy.id, "deploy-log", "Deploy log", ProgramIdentity.Terminal,
            "", "~/deploy", "deploy-tab"), null),
    )
    private val remote = PaneCatalogSource(build, remotePanes, false, false, listOf(
        PaneCatalogTab(deploy.id, "build-tab", "Builds"), PaneCatalogTab(deploy.id, "deploy-tab", "Production"),
    ))
    private val sources = listOf(local, remote)
    private val targets = listOf(SessionTarget(studio, work), SessionTarget(build, deploy))
    private val groups = PaneCatalog.groups(sources, targets, "")

    @Before fun createModel() {
        app.getSharedPreferences(preferences, 0).edit()
            .putString("servers", SavedServers.encode(listOf(studio, build)))
            .putString("active_server", studio.id).commit()
        ui.runOnUiThread { model = RexModel(app, preferences).also { store.put(preferences, it) } }
    }

    @After fun clearModel() {
        ui.runOnUiThread { store.clear() }
        app.deleteSharedPreferences(preferences)
    }

    @Test fun activeTabUsesAFullWidthDeckAndKeepsTabAndPaneActions() {
        var opened: PaneCatalogTarget? = null
        var closing: TerminalCloseTarget? = null
        var ordering: WorkspaceOrderParent? = null
        ui.setContent { Content(fontScale = 2f, onOpen = { opened = it }, onClose = { closing = it }, onReorder = { ordering = it }) }

        ui.onNodeWithText("Editor").assertIsSelected()
        ui.onNodeWithText("Shell prompt").assertDoesNotExist()
        val pane = ui.onNode(hasText("Code review") and hasClickAction()).assertIsDisplayed()
        val viewport = ui.onNodeWithTag("focus-test-surface").getUnclippedBoundsInRoot()
        val paneBounds = pane.getUnclippedBoundsInRoot()
        assertEquals((viewport.right - viewport.left - 32.dp).value, (paneBounds.right - paneBounds.left).value, .5f)
        assertTrue(paneBounds.bottom - paneBounds.top >= 128.dp)
        pane.performClick()
        ui.runOnIdle { assertEquals("review", opened?.pane?.block) }

        ui.onNodeWithContentDescription("Tab actions for Editor").performClick()
        ui.onNodeWithText("Reorder tabs").performClick()
        ui.runOnIdle { assertEquals(WorkspaceOrderParent("editor", studio, work.id), ordering) }
        ui.onNodeWithContentDescription("Pane actions for Code review").performClick()
        ui.onNodeWithText("Close pane").performClick()
        ui.runOnIdle { assertEquals(TerminalCloseTarget(work.id, "review", "Code review", false, listOf("review")), closing) }

        ui.onNodeWithContentDescription("Session tabs").performScrollToIndex(2)
        ui.onNode(hasText("Commands") and hasClickAction()).performClick()
        ui.onNode(hasText("Commands") and hasClickAction()).assertIsSelected()
        ui.onNodeWithText("Shell prompt").assertIsDisplayed()
        ui.onNodeWithText("Code review").assertDoesNotExist()
    }

    @Test fun backPopsDrillDownAndDefersAtTheServerList() {
        var exits = 0
        var opened: PaneCatalogTarget? = null
        ui.setContent { Content(onBack = { exits++ }, onOpen = { opened = it }) }

        Espresso.pressBack()
        ui.runOnIdle { assertEquals(1, exits) }
        ui.onNodeWithText("All servers").performClick()
        ui.onNodeWithText("Build server").performClick()
        ui.onNodeWithText("Deployments").performClick()
        ui.onNodeWithText("Deploy log").performScrollTo().performClick()
        ui.runOnIdle { assertEquals(remotePanes[1], opened) }
        Espresso.pressBack()
        ui.onNodeWithContentDescription("Session actions for Deployments").assertIsDisplayed()
        ui.onNodeWithText("Deploy log").assertDoesNotExist()
        Espresso.pressBack()
        ui.onNodeWithText("Studio").assertIsDisplayed()
        ui.onNodeWithText("Deployments").assertDoesNotExist()
        Espresso.pressBack()
        ui.runOnIdle { assertEquals(2, exits) }
    }

    @Test fun chosenScopeAndTabSurviveRestorationAndMissingCatalogData() {
        var available by mutableStateOf(groups)
        val restoration = StateRestorationTester(ui)
        restoration.setContent { Content(groups = available) }
        ui.onNodeWithText("All servers").performClick()
        ui.onNodeWithText("Build server").performClick()
        ui.onNodeWithText("Deployments").performClick()
        ui.onNode(hasText("Production") and hasClickAction()).performClick()
        restoration.emulateSavedInstanceStateRestore()
        ui.onNodeWithText("Production").assertIsSelected()
        ui.onNodeWithText("Deploy log").assertIsDisplayed()

        ui.runOnIdle { available = groups.map { if (it.server == build) it.copy(sessions = emptyList()) else it } }
        ui.onNodeWithText("Deploy log").assertDoesNotExist()
        ui.runOnIdle { available = groups }
        ui.onNodeWithText("Production").assertIsSelected()
        ui.onNodeWithText("Deploy log").assertIsDisplayed()
        ui.onNodeWithText("Build server").performClick()
        ui.onNodeWithContentDescription("Session actions for Deployments").assertIsDisplayed()
    }

    @Test fun globalSearchFindsAnotherServerAndClearingRestoresTheChosenTab() {
        var query by mutableStateOf("")
        var opened: PaneCatalogTarget? = null
        ui.runOnIdle { model.changeWorkspaceView(WorkspaceView.FOCUS) }
        ui.setContent {
            ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                FloatingNoticeLayer {
                    WorkspaceBrowser(model, model.activeClient, state, windows, work.id, state.selectedBlock, work.label,
                        ready = true, query = query, onQuery = { query = it }, onPane = {},
                        onOpenCatalog = { opened = it; false }, onSelectSession = { false },
                        onServers = {}, onPreferences = {}, onForwards = {}, onNewSession = {}, onClose = {},
                        sources = sources, targets = targets, activeServer = studio)
                }
            }
        }
        ui.onNode(hasText("Commands") and hasClickAction()).performClick()
        ui.onNodeWithText("Shell prompt").assertIsDisplayed()
        ui.onNodeWithContentDescription("Search workspace").performTextReplacement("Deploy log")
        ui.onNode(hasText("Deploy log") and !hasSetTextAction()).assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals(remotePanes[1], opened) }
        ui.onNodeWithContentDescription("Clear search").performClick()
        ui.onNode(hasText("Commands") and hasClickAction()).assertIsSelected()
        ui.onNodeWithText("Shell prompt").assertIsDisplayed()
        ui.onNodeWithText("Deploy log").assertDoesNotExist()
    }

    @Composable private fun Content(
        groups: List<BrowserServerGroup> = this.groups,
        fontScale: Float = 1f,
        onBack: () -> Unit = {},
        onOpen: (PaneCatalogTarget) -> Unit = {},
        onClose: (TerminalCloseTarget) -> Unit = {},
        onReorder: (WorkspaceOrderParent) -> Unit = {},
    ) {
        BackHandler(onBack = onBack)
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                val focus = rememberWorkspaceFocusState(groups, studio, work.id, "editor", true)
                Box(Modifier.fillMaxSize().testTag("focus-test-surface")) {
                    WorkspaceFocus(focus, groups, model, model.activeClient, state, windows, studio, work.id,
                        state.selectedBlock, true, false, true, true, ActivityBadges(), emptyMap(), emptyMap(),
                        onSelectSession = { false }, onOpen = onOpen, onClose = onClose, onReorder = onReorder,
                        serverRow = { group, enter ->
                            if (enter == null) Text(group.server.label)
                            else TextButton(onClick = enter) { Text(group.server.label) }
                        }, sources = sources)
                }
            }
        }
    }
}
