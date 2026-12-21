package io.github.r1x1.concertina

import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class WorkspaceBrowserTest {
    @get:Rule val ui=createComposeRule()
    private val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
    private val preferences="workspace-browser-${System.nanoTime()}"
    private val store=ViewModelStore()
    private lateinit var model:RexModel
    private var browserVisible by mutableStateOf(true)

    private val mac=ServerProfile.create("Test Mac","https://fixture.example","mac")
    private val linux=ServerProfile.create("Ubuntu","https://linux.example","linux")
    private val session=SessionItem("s","Work")
    private val remoteSession=SessionItem("s","Deployments")
    private val targets=listOf(SessionTarget(mac,session),SessionTarget(linux,remoteSession))
    private val windows=listOf(
        WindowItem("tab-a","window-abc123",(1..10).map {BlockItem("p$it","Pane $it")}),
        WindowItem("tab-b","Tasks",listOf(BlockItem("logs","Logs"),BlockItem("shell","Build shell"))),
    )
    private val state=AppState(phase="connected",sessions=listOf(session),selectedSession=session.id,selectedBlock="p1",
        windows=windows,paneCatalog=PaneCatalogSnapshot(emptyList(),false,false),
        programs=windows.flatMap {it.blocks}.associate {it.id to ProgramIdentity.Terminal})
    private val remote=PaneCatalogTarget(linux,remoteSession,
        PaneCatalogEntry("s","p1","Deployment task",ProgramIdentity.Terminal,"","~/infra/builds"),null)
    private val sources=listOf(PaneCatalog.collect(mac,state),PaneCatalogSource(linux,listOf(remote),false,false))
    private var opened:String?=null
    private var catalogPane:PaneCatalogTarget?=null
    private var switched:String?=null
    private var closed:TerminalCloseTarget?=null
    private var creationServer:ServerProfile?=null

    @Before fun createModel() {
        ui.runOnUiThread {model=RexModel(app,preferences);store.put("browser",model)}
    }

    @After fun closeModel() {
        ui.runOnUiThread {store.clear();app.deleteSharedPreferences(preferences)}
    }

    private fun show(current:() -> AppState = {state},sessions:List<SessionTarget> = targets,
        catalog:List<PaneCatalogSource> = sources,canOpenCatalog:Boolean=true,
        onEditServer: ((String) -> Unit)? = null, onReturnToTerminal: (() -> Unit)? = null) {
        ui.setContent {
            var query by remember {mutableStateOf("")}
            ConcertinaTheme(true,ThemeCatalog.defaults[0]) {
                FloatingNoticeLayer { Surface(modifier = Modifier.background(MaterialTheme.colorScheme.background).safeDrawingPadding(),
                    color=MaterialTheme.colorScheme.background) {
                    if (!browserVisible) return@Surface
                    val appState = current()
                    WorkspaceBrowser(model,model.activeClient,appState,appState.windows,appState.selectedSession,appState.selectedBlock,session.label,appState.connected,
                        query=query,onQuery={query=it},onPane={opened=it},
                        onOpenCatalog={catalogPane=it;canOpenCatalog},onSelectSession={switched=it;true},
                        onServers={},onPreferences={},onForwards={},onNewSession={creationServer=it},onClose={closed=it},
                        sources=catalog,targets=sessions,activeServer=mac,onEditServer=onEditServer,
                        onReturnToTerminal=onReturnToTerminal)
                } }
            }
        }
    }

    private fun scrollTo(matcher:SemanticsMatcher) {
        ui.onNode(hasScrollToIndexAction() and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).performScrollToNode(matcher)
    }

    private fun openActions(label: String) {
        val row = hasText(label) and !hasSetTextAction() and SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)
        scrollTo(row)
        ui.onNode(row).performSemanticsAction(SemanticsActions.OnLongClick)
    }

    @Test fun singleTabOpensDirectlyAndRevealsAnIncomingSplit() {
        val solo = windows.last().copy(blocks = windows.last().blocks.take(1))
        var live by mutableStateOf(state.copy(windows = listOf(solo), selectedBlock = "logs"))
        show(current = { live }, sessions = targets.take(1), catalog = sources.take(1))
        ui.onNodeWithText("Tasks").assertIsSelected().performClick()
        assertEquals("logs", opened)
        ui.onNodeWithText("Logs").assertDoesNotExist()
        ui.onNodeWithContentDescription("New pane in Tasks").assertDoesNotExist()
        openActions("Tasks")
        ui.onNodeWithText("New pane").assertIsDisplayed()
        ui.onNodeWithText("Close tab").performClick()
        assertEquals(TerminalCloseTarget("s", "tab-b", "Tasks", true, listOf("logs")), closed)
        ui.runOnIdle { live = live.copy(windows = listOf(windows.last())) }
        ui.onNodeWithContentDescription("Collapse Tasks").performClick()
        ui.onNodeWithText("Logs").assertDoesNotExist()
        ui.runOnIdle { live = live.copy(windows = listOf(solo)) }
        ui.onNodeWithText("Tasks").assertIsSelected()
        ui.runOnIdle { live = live.copy(windows = listOf(windows.last())) }
        ui.onNodeWithText("Logs").assertIsSelected()
    }

    @Test fun paneRowsStackVerticallyAndSearchFindsPanesInTheirTab() {
        val workingState = state.copy(workingBlocks = setOf("p1", "p2", "logs"))
        show(current = { workingState }, sessions=targets.take(1), catalog=sources.take(1))
        val tabSummary = ui.onNode(hasText("Tab 1") and hasText("10 panes") and hasText("2 working"))
        tabSummary.assertIsDisplayed()
        ui.onNodeWithText("window-abc123").assertDoesNotExist()
        val first=ui.onNodeWithText("Pane 1").assertIsSelected().getUnclippedBoundsInRoot()
        val second=ui.onNodeWithText("Pane 2").getUnclippedBoundsInRoot()
        assertEquals(first.left.value,second.left.value,1f)
        assertTrue(second.top>=first.bottom)
        val search=ui.onNodeWithContentDescription("Search workspace")
        search.performTextReplacement("Pane 10")
        tabSummary.assertIsDisplayed()
        ui.onNode(hasText("Pane 10") and hasAnyAncestor(hasContentDescription("Panes in Tab 1")))
            .assertIsDisplayed().performClick()
        assertEquals("p10",opened)
        search.performTextClearance()
        ui.onNodeWithText("Pane 1").assertIsSelected()
    }

    @Test fun tabAndPaneActionsTargetTheirOwnRowsWithoutOpeningATerminal() {
        val tasks = windows[1].copy(layout = listOf(
            PanePlacement("logs", 0f, 0f, .5f, 1f),
            PanePlacement("shell", .5f, 0f, .5f, 1f),
        ))
        show(current = { state.copy(windows = listOf(windows[0], tasks)) })
        ui.onNodeWithContentDescription("Search workspace").performTextReplacement("Test Mac Tasks")
        ui.onNodeWithText("Logs").assertIsDisplayed()
        ui.onNodeWithText("Pane 1").assertDoesNotExist()
        openActions("Tasks")
        ui.onNodeWithText("Close tab").performClick()
        assertEquals(TerminalCloseTarget("s","tab-b","Tasks",true,listOf("logs","shell")),closed)
        openActions("Build shell")
        ui.onNodeWithText("New pane").assertDoesNotExist()
        ui.onNodeWithText("Float pane").assertDoesNotExist()
        ui.onNodeWithText("Split right").assertDoesNotExist()
        ui.onNodeWithText("Split below").assertDoesNotExist()
        ui.onNodeWithText("Rename pane").assertIsDisplayed()
        ui.onNodeWithText("Close pane").performClick()
        assertEquals(TerminalCloseTarget("s","shell","Build shell",false,listOf("shell")),closed)
        assertNull(opened)
        assertNull(catalogPane)
    }

    @Test fun collapsingAndSearchingKeepBothServersWithTheSameSessionIdDistinct() {
        show()
        ui.onNodeWithText("Work").assertDoesNotExist()
        ui.onNodeWithText("Deployments").assertDoesNotExist()
        ui.onNodeWithText("Test Mac").performClick()
        ui.onNodeWithText("Work").performClick()
        ui.onNodeWithContentDescription("Expand Tab 1").performClick()
        ui.onNodeWithText("Pane 1").assertIsSelected()
        ui.onNodeWithText("Work").performClick()
        ui.onNodeWithText("Pane 1").assertDoesNotExist()
        assertNull(switched)
        val search=ui.onNodeWithContentDescription("Search workspace")
        search.performTextReplacement("Pane 1")
        ui.onNode(hasText("Pane 1") and isSelected()).assertIsDisplayed()
        ui.onNodeWithContentDescription("Clear search").performClick()
        ui.onNodeWithText("Pane 1").assertDoesNotExist()
        ui.onNodeWithText("Work").performClick()
        ui.onNodeWithText("Pane 1").assertIsSelected()
        search.performTextReplacement("infra/builds")
        ui.onNodeWithText("Pane 1").assertDoesNotExist()
        ui.onNodeWithText("Ubuntu").assertIsDisplayed()
        ui.onNodeWithText("Deployments").assertIsDisplayed()
        ui.onNodeWithText("Deployment task").performClick()
        assertEquals(remote,catalogPane)
        assertNull(opened)
        search.performTextReplacement("Pane 1")
        ui.onNodeWithText("Deployment task").assertDoesNotExist()
        ui.onNode(hasText("Pane 1") and isSelected()).performClick()
        assertEquals("p1",opened)

        search.performTextReplacement("Deployments")
        openActions("Deployments")
        ui.onNodeWithText("Switch to session").performClick()
        assertEquals(sessionKey(linux.id,remoteSession.id),switched)
        search.performTextClearance()
        scrollTo(hasText("Ubuntu"))
        ui.onNodeWithText("Ubuntu").performClick()
        scrollTo(hasText("Deployments"))
        ui.onNodeWithText("Deployments").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "collapsed"))
    }

    @Test fun paneVisibilitySurvivesDisconnectAndFreshWorkspace() {
        var connection by mutableStateOf(state)
        show(current = { connection }, sessions = targets.take(1), catalog = sources.take(1))
        ui.onNodeWithContentDescription("Collapse Tab 1").performClick()
        ui.onNodeWithText("Pane 1").assertDoesNotExist()
        ui.runOnIdle { connection = state.copy(phase = "disconnected", windows = emptyList()) }
        ui.onNodeWithText("Offline").assertIsDisplayed()
        ui.runOnIdle { browserVisible = false }
        ui.onNodeWithText("Workspace").assertDoesNotExist()
        ui.runOnIdle {
            model = RexModel(app, preferences)
            store.put("browser", model)
            connection = state
            browserVisible = true
        }
        ui.onNodeWithText("Tab 1").assertIsDisplayed()
        ui.onNodeWithText("Pane 1").assertDoesNotExist()
        ui.onNodeWithText("Logs").assertIsDisplayed()
        ui.onNodeWithContentDescription("Expand Tab 1").performClick()
        ui.onNodeWithText("Pane 1").assertIsSelected()
    }

    @Test fun disconnectFadesSessionAndPaneLabelsUntilReconnect() {
        var current by mutableStateOf(state)
        show(current = { current }, sessions=targets.take(1), catalog=sources.take(1))

        fun brightestTextPixel(label: String): Float {
            val pixels = ui.onNodeWithText(label, useUnmergedTree = true).captureToImage().toPixelMap()
            return (0 until pixels.height).maxOf { y ->
                (0 until pixels.width).maxOf { x -> pixels[x, y].luminance() }
            }
        }

        val server = brightestTextPixel("Test Mac")
        val sessionTitle = brightestTextPixel("Work")
        val paneTitle = brightestTextPixel("Pane 1")
        ui.runOnIdle { current = state.copy(phase = "disconnected") }
        ui.onNodeWithText("Offline").assertIsDisplayed()
        assertTrue(brightestTextPixel("Work") < sessionTitle * 0.8f)
        assertTrue(brightestTextPixel("Pane 1") < paneTitle * 0.8f)
        assertEquals(server, brightestTextPixel("Test Mac"), 0.01f)

        ui.runOnIdle { current = state }
        assertEquals(sessionTitle, brightestTextPixel("Work"), 0.01f)
        assertEquals(paneTitle, brightestTextPixel("Pane 1"), 0.01f)
    }

    @Test fun workspaceSlidesInFromTheLeftAndTheTerminalStaysInPlace() {
        ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults.first { it.dark }) { ConcertinaApp(model) } }
        ui.onNodeWithText("Try preview").performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription("Search workspace").fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(hasText("Tab 1") and isSelected()).performClick()
        val grid = ui.onNodeWithContentDescription("Workspace browser")
        grid.assertIsDisplayed()
        ui.mainClock.autoAdvance = false
        fun translation(description: String): Float {
            ui.mainClock.advanceTimeBy(32)
            val node = ui.onNodeWithContentDescription(description)
            val start = node.fetchSemanticsNode().positionInRoot.x
            ui.mainClock.advanceTimeBy(NavigationMillis.toLong() + 60)
            return start - node.fetchSemanticsNode().positionInRoot.x
        }
        grid.performClick()
        assertTrue(translation("Return to terminal") < 0f)
        ui.onNodeWithContentDescription("Return to terminal").performClick()
        assertEquals(0f, translation("Terminal actions"), 0.1f)
    }

    @Test fun offlinePreviewBackPreservesSearchAndAnExplicitWorkspaceVisitCanBeReversed() {
        lateinit var host: android.view.View
        var rootBacks = 0
        ui.setContent {
            host = LocalView.current
            BackHandler { rootBacks++ }
            ConcertinaTheme(false, ThemeCatalog.defaults[1]) { ConcertinaApp(model) }
        }
        ui.onNodeWithText("Try preview").performClick()
        val search=hasContentDescription("Search workspace")
        ui.waitUntil(10_000) {ui.onAllNodes(search).fetchSemanticsNodes().isNotEmpty()}
        val returnToTerminal = ui.onNodeWithContentDescription("Return to terminal")
        returnToTerminal.assertDoesNotExist()
        ui.onNodeWithText("Ready").assertDoesNotExist()
        ui.onNode(search).performTextReplacement("Terminal")
        ui.onNode(search).performImeAction()
        ui.onNode(hasText("Tab 1") and isSelected()).performClick()
        ui.waitUntil(5_000) {ui.onAllNodesWithContentDescription("Terminal actions").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithContentDescription("Terminal actions").assertIsDisplayed()
        ui.onNode(search).assertDoesNotExist()
        ui.waitUntil(5000) {
            ViewCompat.getRootWindowInsets(host)?.isVisible(WindowInsetsCompat.Type.ime()) == false
        }
        androidx.test.espresso.Espresso.pressBack()
        ui.waitUntil(5_000) { ui.onAllNodes(search).fetchSemanticsNodes().isNotEmpty() }
        returnToTerminal.assertDoesNotExist()
        ui.onNode(search).assertTextContains("Terminal")
        ui.onNode(hasText("Tab 1") and isSelected()).assertIsDisplayed().performClick()
        ui.onNodeWithContentDescription("Terminal actions").performClick()
        ui.onNodeWithText("Workspace browser").assertDoesNotExist()
        ui.onNodeWithText("Servers").assertDoesNotExist()
        androidx.test.espresso.Espresso.pressBack()
        ui.onNodeWithContentDescription("Workspace browser").performClick()
        returnToTerminal.assertIsDisplayed()
        ui.onNode(search).assertTextContains("Terminal")

        androidx.test.espresso.Espresso.pressBack()
        ui.onNode(search).assertIsDisplayed()
        ui.onNodeWithContentDescription("Clear search").assertDoesNotExist()
        returnToTerminal.assertIsDisplayed()
        androidx.test.espresso.Espresso.pressBack()
        ui.runOnIdle { assertEquals(0, rootBacks) }
        ui.onNodeWithContentDescription("Terminal actions").assertIsDisplayed()
        ui.onNode(search).assertDoesNotExist()

        androidx.test.espresso.Espresso.pressBack()
        ui.onNode(search).assertIsDisplayed()
        androidx.test.espresso.Espresso.pressBack()
        ui.runOnIdle { assertEquals(1, rootBacks) }
    }

    @Test fun sidebarRetainsTheSearchOnlyDuringItsExit() {
        ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults[0]) { ConcertinaApp(model) } }
        ui.onNodeWithText("Try preview").performClick()
        val terminal = hasText("Tab 1") and isSelected()
        ui.waitUntil(10_000) { ui.onAllNodes(terminal).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(terminal).performClick()
        val workspace = ui.onNodeWithContentDescription("Workspace browser")
        workspace.performClick()
        val search = ui.onNodeWithContentDescription("Search workspace")
        search.performSemanticsAction(SemanticsActions.SetText) { it(androidx.compose.ui.text.AnnotatedString("Term")) }
        search.assertTextContains("Term")
        ui.mainClock.autoAdvance = false
        ui.onNode(terminal).performClick()
        ui.mainClock.advanceTimeBy(NavigationMillis / 2L)
        search.assertTextContains("Term")
        ui.mainClock.autoAdvance = true
        search.assertDoesNotExist()
        workspace.performClick()
        ui.onNodeWithContentDescription("Clear search").assertDoesNotExist()
    }

    @Test fun collapsingATabMovesTheFollowingTabAndCanBeReversed() {
        val small = state.copy(windows = listOf(windows.first().copy(blocks = windows.first().blocks.take(2)), windows.last()))
        show(current = { small }, sessions = targets.take(1), catalog = listOf(PaneCatalog.collect(mac, small)))
        val tab = ui.onNodeWithText("Tab 1")
        val next = ui.onNodeWithText("Tasks")
        val start = next.fetchSemanticsNode().positionInRoot.y
        ui.mainClock.autoAdvance = false
        ui.onNodeWithContentDescription("Collapse Tab 1").performClick()
        ui.mainClock.advanceTimeBy(FeedbackMillis / 2L)
        val halfway = next.fetchSemanticsNode().positionInRoot.y
        assertTrue(halfway < start && halfway > tab.fetchSemanticsNode().positionInRoot.y)
        ui.onNodeWithText("Pane 1").assertIsNotEnabled()
        ui.onNodeWithContentDescription("Expand Tab 1").performClick()
        ui.mainClock.autoAdvance = true
        ui.onNodeWithText("Pane 1").assertIsEnabled()
        assertEquals(start, next.fetchSemanticsNode().positionInRoot.y, 1f)
    }

    @Test fun backClearsSidebarSearchBeforeClosingTheDrawer() {
        ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults.first { it.dark }) { ConcertinaApp(model) } }
        ui.onNodeWithText("Try preview").performClick()
        ui.waitUntil(10_000) { ui.onAllNodes(hasText("Tab 1") and isSelected()).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(hasText("Tab 1") and isSelected()).performClick()
        ui.onNodeWithContentDescription("Workspace browser").performClick()
        val rail = ui.onNodeWithContentDescription("Dismiss sidebar")
        rail.assertIsDisplayed().assertWidthIsAtLeast(48.dp)
        // Apply the search without bringing up Gboard. This Back targets the drawer, independently of IME dismissal.
        ui.onNodeWithContentDescription("Search workspace").performSemanticsAction(SemanticsActions.SetText) {
            it(androidx.compose.ui.text.AnnotatedString("Terminal"))
        }
        ui.onNodeWithContentDescription("Clear search").assertIsDisplayed()
        androidx.test.espresso.Espresso.pressBack()
        ui.waitUntil(5_000) { ui.onAllNodesWithContentDescription("Clear search").fetchSemanticsNodes().isEmpty() }
        rail.assertIsDisplayed()
        androidx.test.espresso.Espresso.pressBack()
        ui.onNodeWithContentDescription("Terminal actions").assertIsDisplayed()
        rail.assertDoesNotExist()
    }

    @Test fun headerReturnClosesTheWorkspaceKeyboardAndClearsTheSearch() {
        lateinit var host: android.view.View
        ui.setContent {
            host = LocalView.current
            ConcertinaTheme(false, ThemeCatalog.defaults[1]) { ConcertinaApp(model) }
        }
        val search = hasContentDescription("Search workspace")
        val workspace = ui.onNodeWithContentDescription("Workspace browser")
        ui.onNodeWithText("Try preview").performClick()
        ui.waitUntil(10_000) { ui.onAllNodes(search).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(hasText("Tab 1") and isSelected()).performClick()
        workspace.assertIsDisplayed().performClick()
        ui.onNode(search).performClick().performTextReplacement("Terminal")
        fun keyboardVisible() = ui.runOnUiThread {
            ViewCompat.getRootWindowInsets(host)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
        ui.waitUntil(5_000) { keyboardVisible() }
        ui.onNodeWithContentDescription("Return to terminal").performClick()
        workspace.assertIsDisplayed()
        ui.waitUntil(5_000) { !keyboardVisible() }
        workspace.performClick()
        ui.onNodeWithContentDescription("Clear search").assertDoesNotExist()
    }

    @Test fun workspaceReturnDisappearsWhenTheOriginalPaneCloses() {
        loadSavedServers()
        val setState = RexConnection::class.java.getDeclaredMethod("setState", AppState::class.java).apply {
            isAccessible = true
        }
        ui.runOnUiThread {
            model.activeClient.close()
            setState.invoke(model.activeClient, state)
            model.openFocusedPane = true
        }
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[1]) { ConcertinaApp(model) } }
        val returnToTerminal = ui.onNodeWithContentDescription("Return to terminal")
        val currentPane = ui.onNode(hasText("Current tab", substring = true))
        ui.onNodeWithContentDescription("Workspace browser").performClick()
        returnToTerminal.assertIsDisplayed()
        currentPane.assertDoesNotExist()

        val remaining = windows.first().copy(blocks = windows.first().blocks.drop(1))
        ui.runOnIdle {
            setState.invoke(model.activeClient, state.copy(selectedBlock = "p2", windows = listOf(remaining, windows[1])))
        }
        returnToTerminal.assertDoesNotExist()
        currentPane.assertIsDisplayed().assertTextContains("Current tab · Tab 1")
        ui.onNodeWithContentDescription("Workspace browser").assertDoesNotExist()
    }

    @Test fun twoFingerSwipeAndTheWorkspaceButtonOpenTheSidebar() {
        ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults[0]) { ConcertinaApp(model) } }
        ui.onNodeWithText("Try preview").performClick()
        val selected = hasText("Tab 1") and isSelected()
        ui.waitUntil(10_000) { ui.onAllNodes(selected).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(selected).performClick()
        ui.onNodeWithContentDescription("Terminal actions").assertIsDisplayed()
        ui.onRoot().performTouchInput {
            down(0, percentOffset(.20f, .45f))
            down(1, percentOffset(.20f, .55f))
            val pull = androidx.compose.ui.geometry.Offset(96.dp.toPx(), 0f)
            updatePointerBy(0, pull)
            updatePointerBy(1, pull)
            move()
        }
        val title = ui.onNodeWithText("Workspace")
        val held = title.fetchSemanticsNode()
        val start = held.positionInRoot
        ui.mainClock.autoAdvance = false
        ui.onRoot().performTouchInput {
            up(0)
            up(1)
        }
        var previousX = start.x
        var sawIntermediateFrame = false
        repeat(NavigationMillis / 16 + 4) {
            ui.mainClock.advanceTimeByFrame()
            val frame = title.fetchSemanticsNode()
            assertEquals("Release replaced the drawer", held.id, frame.id)
            assertEquals(start.y, frame.positionInRoot.y, 1f)
            val x = frame.positionInRoot.x
            assertTrue("Drawer moved backwards", x >= previousX - 1f)
            if (previousX > start.x + 1f && x > previousX + 1f) sawIntermediateFrame = true
            previousX = x
        }
        assertTrue("Drawer should slide through intermediate positions", sawIntermediateFrame)
        ui.mainClock.autoAdvance = true
        val dismiss = ui.onNodeWithContentDescription("Dismiss sidebar")
        dismiss.assertIsDisplayed().assertWidthIsAtLeast(48.dp)
        ui.onNode(selected).assertIsDisplayed().performClick()
        ui.onNodeWithContentDescription("Workspace browser").assertIsDisplayed().performClick()
        ui.onNodeWithContentDescription("Workspace menu").assertIsDisplayed()
        dismiss.assertIsDisplayed().assertWidthIsAtLeast(48.dp)
    }

    @Test fun openingTheSidebarClearsTransientTerminalFeedback() {
        ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults[0]) { ConcertinaApp(model) } }
        ui.onNodeWithText("Try preview").performClick()
        val terminal = hasText("Tab 1") and isSelected()
        ui.waitUntil(10_000) { ui.onAllNodes(terminal).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(terminal).performClick()
        val text = "Loading session tabs. Swipe again in a moment."
        ui.runOnIdle { model.terminalNotice = text }
        ui.onNodeWithText(text).assertIsDisplayed()
        ui.runOnIdle { model.appNotice = RexModel.AppNotice("Terminal unavailable") {} }
        ui.onNodeWithText("Browse").assertIsDisplayed()
        ui.onNodeWithContentDescription("Workspace browser").performClick()
        ui.onNodeWithText("Terminal unavailable").assertIsDisplayed()
        ui.onNodeWithText("Browse").assertDoesNotExist()
        ui.onNodeWithText(text).assertDoesNotExist()
        ui.onNodeWithContentDescription("Dismiss sidebar").performClick()
        ui.onNodeWithText(text).assertDoesNotExist()
    }

    @Test fun noticesDismissWithoutLeavingSettings() {
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[1]) { ConcertinaApp(model) } }
        ui.onNodeWithText("Try preview").performClick()
        val menu = hasContentDescription("Workspace menu")
        ui.waitUntil(5_000) { ui.onAllNodes(menu).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(menu).performClick()
        ui.onNodeWithText("Settings").performClick()
        ui.runOnIdle { model.appNotice = RexModel.AppNotice("Server unavailable") }
        ui.onNodeWithText("Server unavailable").assertIsDisplayed()
        ui.onNodeWithText("Server unavailable").performTouchInput { swipeRight() }
        ui.waitUntil { ui.onAllNodesWithText("Server unavailable").fetchSemanticsNodes().isEmpty() }
        ui.onNodeWithText("Settings").assertIsDisplayed()
    }

    @Test fun anEmptyConnectedServerOffersCreationFromTheBrowser() {
        show(current={AppState(phase="connected")},sessions=emptyList(),catalog=emptyList())
        ui.onNodeWithContentDescription("Search workspace").assertIsDisplayed()
        ui.onAllNodesWithContentDescription("New session on Test Mac").assertCountEquals(1)
        ui.onNodeWithText("New session").assertIsEnabled().performClick()
        assertEquals(mac,creationServer)
    }

    @Test fun anEmptyRemoteServerCreatesItsFirstSessionOnThatServer() {
        show(sessions=listOf(SessionTarget(mac,session)),
            catalog=listOf(PaneCatalog.collect(mac,state),PaneCatalogSource(linux,emptyList(),false,false)))
        val add = hasContentDescription("New session on Ubuntu")
        ui.onAllNodes(add).assertCountEquals(1)
        ui.onNode(add).performClick()
        assertEquals(linux,creationServer)
        assertNull(switched)
    }

    @Test fun incompleteCatalogWarnsOnOneServerOrAboveFilteredResults() {
        show(catalog = listOf(sources.first(), sources.last().copy(incomplete = true, loading = true)))
        val warning = ui.onNodeWithText("Details incomplete")
        warning.assertIsDisplayed()
        ui.onNode(hasText("Ubuntu") and hasText("Details incomplete")).assertExists()
        ui.onNodeWithText("Results may be incomplete.").assertDoesNotExist()
        ui.onNodeWithContentDescription("Search workspace").performTextReplacement("Test Mac")
        ui.mainClock.advanceTimeBy(500)
        warning.assertDoesNotExist()
        ui.onNodeWithText("Results may be incomplete.").assertIsDisplayed()
        ui.onNodeWithText("Updating results…").assertDoesNotExist()
    }

    @Test fun failedOpenAndEmptySearchKeepTheBrowserUsable() {
        show(canOpenCatalog=false)
        val search=ui.onNodeWithContentDescription("Search workspace")
        search.performTextReplacement("Ubuntu infra/builds")
        ui.onNodeWithText("Deployment task").performClick()
        val notice = ui.onNodeWithText("That terminal is unavailable.").assertIsDisplayed()
        assertTrue(notice.getUnclippedBoundsInRoot().top >= search.getUnclippedBoundsInRoot().bottom)
        ui.onNodeWithContentDescription("Refresh workspace").assertIsEnabled()
        ui.onNodeWithText("Refresh").performClick()
        notice.assertDoesNotExist()
        search.performTextReplacement("no-such-workspace-entry")
        ui.onNodeWithText("No matches").assertIsDisplayed()
        ui.onNodeWithText("Clear filter").assertDoesNotExist()
        ui.onNodeWithContentDescription("Clear search").performClick()
        ui.onNodeWithText("Work").assertDoesNotExist()
        ui.onNodeWithText("Test Mac").assertIsDisplayed()
    }

    @Test fun workingPanesUseCalmStatusWithoutIndeterminateProgressBars() {
        val workingState = state.copy(workingBlocks = setOf("p1", "logs"))
        show(current = { workingState })
        ui.onNodeWithText("Workspace").assertIsDisplayed()
        ui.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo),
        ).assertCountEquals(0)
        ui.onAllNodesWithText("Working").onFirst().assertIsDisplayed()
    }

    private fun loadSavedServers(profiles: List<ServerProfile> = listOf(mac, linux)) {
        ui.runOnUiThread {
            store.clear()
            app.getSharedPreferences(preferences, 0).edit()
                .putString("servers", SavedServers.encode(profiles)).apply()
            model=RexModel(app,preferences)
            store.put("browser",model)
        }
    }

    private fun SemanticsNodeInteraction.assertSingleLine() {
        val layouts = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { read -> assertTrue(read(layouts)) }
        val layout = layouts.single()
        assertEquals(layout.layoutInput.text.text, 1, layout.lineCount)
        assertFalse(layout.isLineEllipsized(0))
    }

    @Test fun serverContextMenuShowsConnectionDetailsWithoutExpandingTheServer() {
        var editedServer: String? = null
        val identity = "build.account@example.org"
        val info = RexServerInfo(
            version = "1.0.2-preview.2", platform = "windows_amd64", apiRevision = 37,
            commit = "0123456789", builtAt = "2026-12-07T00:00:00Z",
        )
        show(
            current = { state.copy(identity = identity, serverInfo = info) },
            onEditServer = { editedServer = it },
        )
        val server = ui.onNode(hasText(mac.label) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick))
        val menu = hasAnyAncestor(isPopup())
        server.performTouchInput { longClick() }
        ui.onNode(isPopup()).assertWidthIsAtLeast(280.dp)
        for (value in listOf(mac.endpoint, "Connected", info.version, info.platformLabel, "37",
            info.buildLabel, "Connected as", identity)) {
            ui.onNode(hasText(value) and menu).assertIsDisplayed().assertSingleLine()
        }
        ui.onNode(hasText("Edit server") and menu).performClick()
        ui.runOnIdle { assertEquals(mac.id, editedServer) }
        ui.onNode(hasText(session.label) and hasClickAction()).assertDoesNotExist()
        server.performClick()
        ui.onNode(hasText(session.label) and hasClickAction()).assertIsDisplayed()
    }

    @Test fun narrowServerDetailsGiveLongValuesTheirOwnLineAtLargeFontScale() {
        val identity = "build@example.org"
        ui.setContent {
            val density = Density(LocalDensity.current.density, fontScale = 1.5f)
            CompositionLocalProvider(LocalDensity provides density) {
                ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                    ServerDetails(RexServerInfo(apiRevision = 37), identity, Modifier.width(240.dp))
                }
            }
        }
        fun bounds(text: String) = ui.onNodeWithText(text).getUnclippedBoundsInRoot()
        assertEquals(bounds("API revision").top, bounds("37").top)
        val label = bounds("Connected as")
        val account = bounds(identity)
        assertTrue(account.top >= label.bottom)
        assertEquals(label.left, account.left)
        ui.onNodeWithText(identity).assertSingleLine()
    }

    @Test fun offlineServerContextMenuOpensTheEditorAndReturnsToWorkspace() {
        val offline = linux.copy(endpoint = "https://build-node.team.example")
        loadSavedServers(listOf(mac, offline))
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[1]) { ConcertinaApp(model) } }
        val server = ui.onNode(hasText(offline.label) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick))
        val menu = hasAnyAncestor(isPopup())
        server.performTouchInput { longClick() }
        ui.onNode(hasText(offline.endpoint) and menu).assertIsDisplayed().assertSingleLine()
        ui.onNode(hasText("Offline") and menu).assertIsDisplayed()
        ui.onNode(hasText("Edit server") and menu).performClick()
        ui.onNodeWithText("Server URL").assertTextContains(offline.endpoint)
        ui.onNodeWithContentDescription("Back to workspace").performClick()
        server.assertIsDisplayed()
        ui.runOnIdle {
            assertEquals(mac.id, model.activeServerId)
            assertFalse(model.hasRequestedConnections)
        }
    }

    @Test fun visibleEditButtonUpdatesTheSavedServerInPlace() {
        loadSavedServers()
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[1]) { ConcertinaApp(model) } }
        ui.onNodeWithContentDescription("Workspace menu").performClick()
        ui.onNodeWithText("Servers").performClick()
        ui.onNodeWithContentDescription("Edit server Ubuntu").assertIsDisplayed().performClick()
        ui.onNodeWithText("Edit server").assertIsDisplayed()
        ui.onNodeWithText("Name").assertTextContains(linux.label).performTextReplacement("Build box")
        val url = ui.onNodeWithText("Server URL")
        url.assertTextContains(linux.endpoint).performTextReplacement(mac.endpoint)
        ui.onNodeWithText("Save").performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithText("That server is already saved").fetchSemanticsNodes().isNotEmpty() }

        val updated = linux.copy(label = "Build box", endpoint = "https://build.example")
        url.performTextReplacement(updated.endpoint)
        ui.onNodeWithText("Save").performClick()
        val edit = hasContentDescription("Edit server Build box")
        ui.waitUntil(10_000) { ui.onAllNodes(edit).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(edit).assertIsDisplayed()
        ui.runOnIdle {
            val saved = app.getSharedPreferences(preferences, 0).getString("servers", null)
            assertEquals(listOf(mac, updated), SavedServers.decode(saved, ""))
            assertEquals(mac.id, model.activeServerId)
            assertFalse(model.hasRequestedConnections)
        }
    }

    @Test fun changingTheViewedOfflineServersAddressReturnsToItsList() {
        loadSavedServers()
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[1]) { ConcertinaApp(model) } }
        ui.onNodeWithContentDescription("Workspace menu").performClick()
        ui.onNodeWithText("Servers").performClick()
        val edit = hasContentDescription("Edit server Test Mac")
        ui.onNode(edit).performClick()
        ui.onNodeWithText("Server URL").performTextReplacement("https://studio.example")
        ui.onNodeWithText("Save").performClick()
        ui.waitUntil(10_000) { ui.onAllNodes(edit).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(hasContentDescription("Server Test Mac") and hasText("https://studio.example")).assertIsDisplayed()
        ui.runOnIdle {
            assertEquals(mac.id, model.activeServerId)
            assertFalse(model.hasRequestedConnections)
        }
    }

    @Test fun connectingFromTheOutlineKeepsTheCurrentServerAndWorkspace() {
        MockWebServer().use { peer ->
            peer.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            peer.start(InetAddress.getByName("127.0.0.1"), 0)
            loadSavedServers(listOf(mac, linux.copy(endpoint = "http://127.0.0.1:${peer.port}")))
            ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults[0]) { ConcertinaApp(model) } }
            ui.onNodeWithContentDescription("Connect to Ubuntu").performClick()
            assertNotNull(peer.takeRequest(10, TimeUnit.SECONDS))
            ui.onNodeWithContentDescription("Search workspace").assertIsDisplayed()
            ui.runOnIdle {
                assertEquals(mac.id, model.activeServerId)
                assertTrue(model.connectionRequested(linux.id))
                model.disconnectServer(linux.id)
            }
        }
    }

    @Test fun offlineEndpointsHaveTheirOwnLineAtPortraitFontScales() {
        val longEndpoint = linux.copy(endpoint = "https://build.continuous-integration.preview.example")
        val profiles = listOf(mac, longEndpoint)
        loadSavedServers(profiles)
        var fontScale by mutableFloatStateOf(1f)
        ui.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                Box(Modifier.width(390.dp)) {
                    ConcertinaTheme(true, ThemeCatalog.defaults[0]) { ConcertinaApp(model) }
                }
            }
        }
        for (scale in listOf(1f, 1.5f)) {
            ui.runOnIdle { fontScale = scale }
            val statuses = ui.onAllNodesWithText("Offline", useUnmergedTree = true).assertCountEquals(profiles.size)
            profiles.forEachIndexed { index, server ->
                val status = statuses[index].assertIsDisplayed().getUnclippedBoundsInRoot()
                val url = ui.onNodeWithText(server.endpoint, useUnmergedTree = true).assertIsDisplayed()
                assertTrue(url.getUnclippedBoundsInRoot().top >= status.bottom)
                val connect = ui.onNodeWithContentDescription("Connect to ${server.label}")
                    .assertIsEnabled().getUnclippedBoundsInRoot()
                assertTrue(connect.bottom - connect.top >= 48.dp)
                val layouts = mutableListOf<TextLayoutResult>()
                url.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { read -> assertTrue(read(layouts)) }
                assertEquals(1, layouts.single().lineCount)
                if (server == longEndpoint) assertTrue(layouts.single().isLineEllipsized(0))
            }
        }
    }

    @Test fun serverEditorBackDiscardsEditsAndReturnsToTheServerList() {
        loadSavedServers()
        ui.runOnUiThread { model.previewServer(mac.id) }
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[1]) { ConcertinaApp(model) } }
        ui.onNodeWithContentDescription("Workspace menu").performClick()
        ui.onNodeWithText("Servers").performClick()
        val edit = hasContentDescription("Edit server Ubuntu")
        ui.onNode(edit).performClick()
        ui.onNodeWithText("Server URL").assertTextContains(linux.endpoint)
        ui.onNodeWithText("Name").assertTextContains(linux.label).performTextReplacement("Unsaved")
        ui.onNodeWithContentDescription("Back to servers").performClick()
        ui.onNode(edit).assertIsDisplayed()
        ui.runOnIdle {
            assertEquals(listOf(mac, linux), model.servers)
            assertEquals(mac.id, model.activeServerId)
            assertFalse(model.hasRequestedConnections)
        }
    }

    @Test fun disabledServerRemainsEditableWithoutProbingOrConnecting() {
        MockWebServer().use { peer ->
            peer.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            peer.start(InetAddress.getByName("127.0.0.1"), 0)
            val server = mac.copy(endpoint = "http://127.0.0.1:${peer.port}")
            loadSavedServers(listOf(server.copy(enabled = false)))
            ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[1]) { ConcertinaApp(model) } }
            val toggle = ui.onNodeWithText("Server enabled")
            ui.onNodeWithText(server.label).assertIsDisplayed()
            ui.onNodeWithText("Disabled").assertIsDisplayed()
            val connect = ui.onNodeWithContentDescription("Connect to ${server.label}")
            connect.assertDoesNotExist()
            ui.onNodeWithContentDescription("Edit server ${server.label}").performClick()
            ui.mainClock.advanceTimeBy(1_000)
            toggle.assertIsOff().performClick()
            // Even a pending enable must wait for Save before checking the URL.
            ui.mainClock.advanceTimeBy(1_000)
            assertNull(peer.takeRequest(1, TimeUnit.SECONDS))
            ui.onNodeWithText("Save").performClick()
            ui.waitUntil(5_000) { model.activeServer.enabled }
            connect.assertIsDisplayed()
            ui.runOnIdle { assertFalse(model.hasRequestedConnections) }
            openActions(server.label)
            ui.onNode(hasText("Edit server") and hasAnyAncestor(isPopup())).performClick()
            toggle.assertIsOn().performClick()
            ui.onNodeWithText("Save").performClick()
            ui.waitUntil(5_000) { !model.activeServer.enabled }
            connect.assertDoesNotExist()
            ui.onNodeWithText("Disabled").assertIsDisplayed()
        }
    }

    @Test fun disablingSuspendsTheConnectionAcrossRestartsUntilReenabled() {
        MockWebServer().use { peer ->
            repeat(2) { peer.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)) }
            peer.start(InetAddress.getByName("127.0.0.1"), 0)
            val server = linux.copy(endpoint = "http://127.0.0.1:${peer.port}")
            loadSavedServers(listOf(mac, server))
            ui.runOnUiThread { model.connectServer(server.id, select = false) }
            assertNotNull(peer.takeRequest(10, TimeUnit.SECONDS))
            val prefs = app.getSharedPreferences(preferences, 0)
            ui.runOnUiThread {
                assertNull(model.saveServer(server.id, server.label, server.endpoint, enabled = false))
                assertFalse(model.connectionRequested(server.id))
                assertTrue(BackgroundAlerts.servers(prefs).isEmpty())
                store.clear()
                model = RexModel(app, preferences)
                store.put("browser", model)
                model.connectServer(server.id)
                model.retryServer(server.id)
                assertEquals(mac.id, model.activeServerId)
                assertFalse(model.hasRequestedConnections)
            }
            assertNull(peer.takeRequest(1, TimeUnit.SECONDS))
            ui.runOnUiThread {
                assertNull(model.saveServer(server.id, server.label, server.endpoint, enabled = true))
                assertEquals(listOf(server), BackgroundAlerts.servers(prefs))
                assertEquals(mac.id, model.activeServerId)
            }
            assertNotNull(peer.takeRequest(10, TimeUnit.SECONDS))
            ui.runOnUiThread { model.disconnectServer(server.id) }
        }
    }

    @Test fun changingAMaintainedServersUrlReconnectsItInTheBackground() {
        val offline = linux.copy(endpoint = "http://127.0.0.1:1")
        loadSavedServers(listOf(mac, offline))
        MockWebServer().use { replacement ->
            replacement.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            replacement.start(InetAddress.getByName("127.0.0.1"), 0)
            val url = "http://127.0.0.1:${replacement.port}"
            ui.runOnUiThread {
                model.connectServer(offline.id, select = false)
                assertNull(model.saveServer(offline.id, offline.label, url))
                assertEquals(mac.id, model.activeServerId)
            }
            assertNotNull(replacement.takeRequest(10, TimeUnit.SECONDS))
            ui.runOnUiThread { model.disconnectServer(offline.id) }
        }
    }

    @Test fun serversHeaderReordersSavedProfilesWithoutSwitching() {
        loadSavedServers()
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[1]) {
            ServersSheet(model, rememberLazyListState(), onEditor = {}, onDismiss = {})
        } }
        val reorder=ui.onNodeWithText("Reorder")
        ui.onNodeWithContentDescription("Add server").assertIsDisplayed()
        reorder.assertIsDisplayed().performClick()
        val ubuntu = ui.onNodeWithContentDescription("Reorder Ubuntu").assertIsDisplayed()
        val macRow = ui.onNodeWithContentDescription("Reorder Test Mac").assertIsDisplayed()
        ui.onNodeWithText("Ubuntu").assertIsDisplayed()
        val distance = with(ui.density) {
            (macRow.getUnclippedBoundsInRoot().top - ubuntu.getUnclippedBoundsInRoot().top - 4.dp).toPx()
        }
        ubuntu.performTouchInput { swipe(center, center.copy(y = center.y + distance)) }
        ui.onNodeWithText("Done").performClick()
        assertTrue(ui.onNodeWithText("Ubuntu").getUnclippedBoundsInRoot().top <
            ui.onNodeWithText("Test Mac").getUnclippedBoundsInRoot().top)
        ui.onNodeWithText("Work").assertDoesNotExist()
        ui.runOnIdle {
            assertEquals(mac.id,model.activeServerId)
            val saved=app.getSharedPreferences(preferences,0).getString("servers",null)
            assertEquals(listOf(linux,mac),SavedServers.decode(saved,""))
            model.forgetServer(linux.id)
        }
        reorder.assertDoesNotExist()
    }

    @Test fun serverReorderOpensAtTheProfileVisibleInTheServerList() {
        loadSavedServers((1..40).map { ServerProfile.create("Server $it", "https://server-$it.example", "server-$it") })
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[1]) {
            ServersSheet(model, rememberLazyListState(initialFirstVisibleItemIndex = 19), onEditor = {}, onDismiss = {})
        } }
        ui.onNodeWithContentDescription("Server Server 20").assertIsDisplayed()
        ui.onNodeWithText("Reorder").performClick()
        ui.onNodeWithContentDescription("Reorder Server 20").assertIsDisplayed().performTouchInput { click() }
        ui.onNodeWithText("Move up").assertIsDisplayed()
        ui.onNodeWithContentDescription("Reorder Server 1").assertDoesNotExist()
    }

    @Test fun tabReorderKeepsSidebarHeadingAlignedAndBackReturnsToWorkspace() {
        var returned = false
        show(onReturnToTerminal = { returned = true })
        val title = ui.onNodeWithText("Workspace", useUnmergedTree = true)
        val position = title.fetchSemanticsNode().positionInRoot
        ui.onNodeWithText("Test Mac").performClick()
        ui.onNodeWithText("Work").performClick()
        openActions("Tab 1")
        ui.onNodeWithText("Reorder tabs").performClick()
        assertEquals(position, ui.onNodeWithText("Reorder tabs").fetchSemanticsNode().positionInRoot)
        ui.onNodeWithContentDescription("Finish reordering").performClick()
        title.assertIsDisplayed()
        assertFalse(returned)
        ui.onNodeWithContentDescription("Return to terminal").performClick()
        assertTrue(returned)
    }

    @Test fun contextMenusReorderFullSiblingListsFromSearch() {
        val other = SessionItem("other","Other session")
        val search = ui.onNodeWithContentDescription("Search workspace")
        val done = ui.onNodeWithText("Done")
        show(current={ state.copy(sessions=listOf(session,other)) },
            sessions=targets + SessionTarget(mac,other))
        search.performTextReplacement("Build shell")
        openActions("Work")
        ui.onNodeWithText("Reorder sessions").performClick()
        ui.onNodeWithContentDescription("Reorder Work").assertIsDisplayed()
        ui.onNodeWithContentDescription("Reorder Other session").assertIsDisplayed()
        ui.onNodeWithContentDescription("Reorder Deployments").assertDoesNotExist()
        ui.onNodeWithText("Tasks").assertDoesNotExist()
        done.performClick()
        ui.onNodeWithText("Other session").assertDoesNotExist()
        openActions("Tasks")
        ui.onNodeWithText("Reorder tabs").performClick()
        ui.onNodeWithContentDescription("Reorder Tasks").assertIsDisplayed()
        ui.onNodeWithContentDescription("Reorder Tab 1").assertIsDisplayed()
        ui.onNodeWithContentDescription("Reorder Work").assertDoesNotExist()
        done.performClick()
        ui.onNodeWithText("Tab 1").assertDoesNotExist()
        openActions("Build shell")
        ui.onNodeWithText("Reorder panes").performClick()
        ui.onNodeWithContentDescription("Reorder Build shell").assertIsDisplayed()
        ui.onNodeWithContentDescription("Reorder Logs").assertIsDisplayed()
        ui.onNodeWithContentDescription("Reorder Pane 1").assertDoesNotExist()
        done.performClick()
        ui.onNodeWithText("Logs").assertDoesNotExist()
        ui.onNodeWithContentDescription("Reorder Build shell").assertDoesNotExist()
        search.assertTextContains("Build shell")
        assertNull(opened)
        assertNull(switched)
    }

    @Test fun reorderFromSearchKeepsTheChosenPaneVisibleInALongBranch() {
        val panes = (1..40).map { BlockItem("p$it", "Pane $it") } + BlockItem("focus", "Chosen pane")
        val wide = state.copy(windows = listOf(WindowItem("tab-a", "Tasks", panes)))
        show(current = { wide }, sessions = targets.take(1), catalog = sources.take(1))
        val search = ui.onNodeWithContentDescription("Search workspace")
        search.performTextReplacement("Chosen pane")
        openActions("Chosen pane")
        ui.onNodeWithText("Reorder panes").performClick()
        ui.onNodeWithContentDescription("Reorder Chosen pane").assertIsDisplayed()
        ui.onNodeWithText("Done").performClick()
        search.assertTextContains("Chosen pane")
        ui.onNode(hasText("Chosen pane") and !hasSetTextAction()).assertIsDisplayed()
    }

    @Test fun workspaceMenuGroupsAppDestinationsAndKeepsPaneActionsInTheTerminal() {
        show()
        ui.onNodeWithContentDescription("Manage servers").assertDoesNotExist()
        ui.onNodeWithContentDescription("Workspace menu").performClick()
        listOf("Servers", "Port forwarding", "Settings").forEach {
            ui.onAllNodesWithText(it).assertCountEquals(1)
            ui.onNodeWithText(it).assertIsDisplayed()
        }
        ui.onNodeWithText("Take control").assertDoesNotExist()
        ui.onNodeWithText("Activity").assertIsNotSelected()
        ui.onNodeWithText("Sessions").assertIsSelected()
    }

    @Test fun activityHasIndependentSearchAndReturnsToSessions() {
        show()
        ui.onNodeWithText("Activity").performClick().assertIsSelected()
        val activity = ui.onNodeWithContentDescription("Search activity")
        activity.performTextInput("Test")
        activity.performImeAction()
        ui.onNodeWithText("Sessions").performClick()
        val search = ui.onNodeWithContentDescription("Search workspace").fetchSemanticsNode()
        assertEquals("",search.config[SemanticsProperties.EditableText].text)
        ui.onNodeWithText("Test Mac").assertIsDisplayed()
    }

    @Test fun activityChoiceSurvivesClosingTheWorkspaceAndRestarting() {
        show()
        fun reopen(restart: Boolean) {
            ui.runOnIdle { browserVisible = false }
            ui.onNodeWithText("Workspace").assertDoesNotExist()
            ui.runOnIdle {
                // Opening a pane takes Activity off screen without changing the chosen tab.
                model.showActivity(false)
                if (restart) {
                    model = RexModel(app, preferences)
                    store.put("browser", model)
                    assertFalse(model.activityOpen)
                }
                browserVisible = true
            }
        }
        ui.onNodeWithText("Activity").performClick().assertIsSelected()
        reopen(restart = false)
        ui.onNodeWithText("Activity").assertIsSelected()
        reopen(restart = true)
        ui.onNodeWithText("Activity").assertIsSelected()
        ui.onNodeWithText("Sessions").performClick().assertIsSelected()
        reopen(restart = true)
        ui.onNodeWithText("Sessions").assertIsSelected()
    }

    @Test fun expandedSessionShowsItsTabsAndPanesDirectlyBeneathIt() {
        show(sessions=targets.take(1), catalog=sources.take(1))
        val header = ui.onNodeWithText("Work").getUnclippedBoundsInRoot()
        val tab = ui.onNodeWithText("Tab 1").getUnclippedBoundsInRoot()
        val add = ui.onNodeWithContentDescription("New pane in Tab 1").getUnclippedBoundsInRoot()
        val pane = ui.onNodeWithText("Pane 1").getUnclippedBoundsInRoot()
        assertTrue(tab.top >= header.bottom)
        assertTrue(pane.left >= header.left)
        assertTrue(pane.top >= tab.bottom)
        assertTrue(add.left >= tab.right)
        assertTrue(tab.bottom - tab.top >= 47.9.dp && add.right - add.left >= 47.9.dp)
        ui.onNodeWithText("Work").performClick()
        ui.onNodeWithText("Tab 1").assertDoesNotExist()
    }

    @Test fun activeSessionStaysInItsStablePositionInsteadOfJumpingToTheTop() {
        val earlier = SessionItem("earlier", "Alpha")
        val multiSessions = listOf(earlier, session)
        val multiState = state.copy(sessions = multiSessions, selectedSession = session.id)
        val multiTargets = listOf(SessionTarget(mac, earlier), SessionTarget(mac, session))
        val multiSources = listOf(PaneCatalog.collect(mac, multiState))
        show(current = { multiState }, sessions = multiTargets, catalog = multiSources)
        val alphaBounds = ui.onNodeWithText("Alpha").getUnclippedBoundsInRoot()
        val workBounds = ui.onNodeWithText("Work").getUnclippedBoundsInRoot()
        assertTrue(workBounds.top >= alphaBounds.bottom)
    }

    @Test fun outlineAlignsSiblingLabelsAndSeparatesServerGroups() {
        val personal = SessionItem("personal", "Personal")
        val builds = SessionItem("builds", "Builds")
        val sessions = listOf(personal, session, builds)
        val current = state.copy(sessions = sessions, workingBlocks = setOf("p1"))
        val buildPane = PaneCatalogTarget(mac, builds,
            PaneCatalogEntry(builds.id, "log", "Release log", ProgramIdentity.Terminal, "", "~/builds", "logs"), null)
        val local = PaneCatalog.collect(mac, current)
        val catalog = listOf(local.copy(panes = local.panes + buildPane,
            tabs = local.tabs + listOf(PaneCatalogTab(builds.id, "logs", "Logs"), PaneCatalogTab(builds.id, "shell", "Shell"))), sources.last())
        val details = mapOf(personal.id to SessionDetail("", 1, 1), session.id to SessionDetail("", 2, 12), builds.id to SessionDetail("", 2, 1))
        show(current = { current }, sessions = sessions.map { SessionTarget(mac, it, details[it.id]) } + targets.last(), catalog = catalog)
        ui.onNodeWithText("Test Mac").performClick()

        fun row(label: String) = ui.onNodeWithText(label).getUnclippedBoundsInRoot()
        fun title(label: String) = ui.onNodeWithText(label, useUnmergedTree = true).getUnclippedBoundsInRoot()
        // A short landscape window only composes a few rows at once.
        val serverLeft = title("Test Mac").left
        scrollTo(hasText("Work"))
        val workLeft = title("Work").left
        assertEquals(title("Personal").left.value, workLeft.value, 1f)
        assertTrue(serverLeft < workLeft)
        val siblingGap = row("Work").top - row("Personal").bottom
        val add = ui.onNodeWithContentDescription("New tab in Work").getUnclippedBoundsInRoot()
        assertTrue(add.right - add.left >= 47.9.dp)
        scrollTo(hasText("Ubuntu"))
        val buildsLeft = title("Builds").left
        assertEquals(workLeft.value, buildsLeft.value, 1f)
        val groupGap = row("Ubuntu").top - row("Builds").bottom
        assertTrue(groupGap > siblingGap)

        ui.onNodeWithText("Builds").performClick()
        scrollTo(hasText("Logs"))
        ui.onNodeWithText("Logs").performClick()
        ui.onNodeWithText("Release log").assertDoesNotExist()
        assertTrue(title("Logs").left > buildsLeft)
        assertEquals(buildPane, catalogPane)
    }

    @Test fun largeSessionStatusKeepsTheNewTabActionReachable() {
        var created = false
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.5f)) {
                ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                    WorkspaceSession(model, SessionTarget(mac, session, SessionDetail("", 12, 32)),
                        current = true, expanded = false, preview = false,
                        status = SessionRowStatus(label = "5 unread updates", unread = 5), canCreateTab = true,
                        onNewTab = { created = true }, onReorder = null, onToggle = {}, onSelect = {},
                        modifier = Modifier.width(320.dp))
                }
            }
        }
        val counts = ui.onNodeWithText("12 tabs", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val status = ui.onNodeWithText("5 unread updates", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val add = ui.onNodeWithContentDescription("New tab in Work")
        assertTrue(counts.right <= status.left)
        assertTrue(status.right <= add.getUnclippedBoundsInRoot().left)
        add.performClick()
        assertTrue(created)
    }
}
