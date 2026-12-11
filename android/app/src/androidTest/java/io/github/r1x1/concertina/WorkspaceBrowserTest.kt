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
        onEditServer: ((String) -> Unit)? = null) {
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
                        view=WorkspaceView.OVERVIEW,
                        sources=catalog,targets=sessions,activeServer=mac,onEditServer=onEditServer)
                } }
            }
        }
    }

    private fun scrollTo(matcher:SemanticsMatcher) {
        ui.onNode(hasScrollToIndexAction() and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).performScrollToNode(matcher)
    }

    @Test fun tabsStackVerticallyAndTheirPaneStripsScrollIndependently() {
        show(sessions=targets.take(1), catalog=sources.take(1))
        ui.onNodeWithText("Tab 1").assertIsDisplayed()
        ui.onNodeWithText("window-abc123").assertDoesNotExist()
        val first=ui.onNodeWithText("Pane 1").assertIsSelected().getUnclippedBoundsInRoot()
        val second=ui.onNodeWithText("Pane 2").getUnclippedBoundsInRoot()
        assertTrue(second.left>first.left)
        assertEquals(first.top.value,second.top.value,1f)
        val other=ui.onNodeWithText("Logs").getUnclippedBoundsInRoot()
        assertTrue(other.top>first.bottom)
        val strip=ui.onNodeWithContentDescription("Panes in Tab 1")
        strip.performScrollToNode(hasText("Pane 10"))
        ui.onNodeWithText("Pane 10").assertIsDisplayed().performClick()
        assertEquals("p10",opened)
        assertEquals(other.left.value,ui.onNodeWithText("Logs").getUnclippedBoundsInRoot().left.value,1f)
        val search=ui.onNodeWithContentDescription("Search workspace")
        search.performTextReplacement("Pane 2")
        ui.onNode(hasText("Pane 2") and hasAnyAncestor(hasContentDescription("Panes in Tab 1"))).assertIsDisplayed()
        search.performTextClearance()
        ui.onNodeWithText("Pane 10").assertIsDisplayed()
    }

    @Test fun tabAndPaneActionsTargetTheirOwnRowsWithoutOpeningATerminal() {
        show()
        ui.onNodeWithContentDescription("Search workspace").performTextReplacement("Test Mac Tasks")
        ui.onNodeWithText("Logs").assertIsDisplayed()
        ui.onNodeWithText("Pane 1").assertDoesNotExist()
        val tab=hasContentDescription("Tab actions for Tasks")
        scrollTo(tab)
        ui.onNode(tab).performClick()
        ui.onNodeWithText("Close tab").performClick()
        assertEquals(TerminalCloseTarget("s","tab-b","Tasks",true,listOf("logs","shell")),closed)
        ui.onNodeWithContentDescription("Pane actions for Build shell").performScrollTo().performClick()
        ui.onNodeWithText("New pane").assertIsDisplayed().assertHasClickAction()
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
        ui.onNodeWithText("Tab 1").performClick()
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
        ui.onNodeWithContentDescription("Session actions for Deployments").performClick()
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
        ui.onNodeWithText("Tab 1").performClick()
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
        ui.onNodeWithText("Tab 1").performClick()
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
        ui.runOnUiThread { model.changeWorkspaceView(WorkspaceView.OVERVIEW) }
        ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults.first { it.dark }) { ConcertinaApp(model) } }
        ui.onNodeWithText("Try preview").performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription("Search workspace").fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(hasText("Terminal") and isSelected()).performClick()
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
        ui.runOnUiThread { model.changeWorkspaceView(WorkspaceView.OVERVIEW) }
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
        ui.onAllNodesWithText("Active").assertCountEquals(1)
        ui.onNodeWithText("Ready").assertDoesNotExist()
        ui.onNode(search).performTextReplacement("Terminal")
        ui.onNode(search).performImeAction()
        ui.onNode(hasText("Terminal") and isSelected()).performClick()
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
        ui.onNode(hasText("Terminal") and isSelected()).assertIsDisplayed().performClick()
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
        ui.runOnIdle { assertEquals(1, rootBacks) }
        returnToTerminal.performClick()
        ui.onNodeWithContentDescription("Terminal actions").assertIsDisplayed()
        ui.onNode(search).assertDoesNotExist()

        androidx.test.espresso.Espresso.pressBack()
        ui.onNode(search).assertIsDisplayed()
        androidx.test.espresso.Espresso.pressBack()
        ui.runOnIdle { assertEquals(2, rootBacks) }
    }

    @Test fun sidebarPreferencePersistsAndOnlyOpensOverAnExistingPane() {
        ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults.first { it.dark }) { ConcertinaApp(model) } }
        ui.onNodeWithText("Try preview").performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription("Workspace menu").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("Workspace menu").performClick()
        ui.onNodeWithText("Settings").performClick()
        ui.onNodeWithText("Display").performClick()
        ui.onNodeWithText("Workspace view").performClick()
        ui.onNode(hasText("Sidebar") and isSelected()).assertIsDisplayed()
        ui.onNodeWithText("Focus").assertIsDisplayed()
        ui.onNodeWithText("Overview").performClick()
        ui.onNodeWithText("Workspace view").performClick()
        ui.onNode(hasText("Overview") and isSelected()).assertIsDisplayed()
        ui.onNodeWithText("Sidebar").performClick()
        ui.runOnIdle {
            assertEquals(WorkspaceView.SIDEBAR, model.workspaceView)
            assertEquals("SIDEBAR", app.getSharedPreferences(preferences, 0).getString("workspace_view", null))
            val restored = RexModel(app, preferences)
            store.put("restored", restored)
            assertEquals(WorkspaceView.SIDEBAR, restored.workspaceView)
            assertEquals(WorkspaceView.SIDEBAR, WorkspaceView.restore("unknown"))
        }
        ui.onNodeWithContentDescription("Back to settings").performClick()
        ui.onNodeWithContentDescription("Close settings").performClick()
        ui.onNodeWithContentDescription("Dismiss sidebar").assertDoesNotExist()
        ui.onNode(hasText("Terminal") and isSelected()).performClick()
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

    @Test fun headerReturnClosesTheWorkspaceKeyboardAndKeepsTheSearch() {
        ui.runOnUiThread { model.changeWorkspaceView(WorkspaceView.OVERVIEW) }
        lateinit var host: android.view.View
        ui.setContent {
            host = LocalView.current
            ConcertinaTheme(false, ThemeCatalog.defaults[1]) { ConcertinaApp(model) }
        }
        val search = hasContentDescription("Search workspace")
        val workspace = ui.onNodeWithContentDescription("Workspace browser")
        ui.onNodeWithText("Try preview").performClick()
        ui.waitUntil(10_000) { ui.onAllNodes(search).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(hasText("Terminal") and isSelected()).performClick()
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
        ui.onNode(search).assertTextContains("Terminal")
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
        val currentPane = ui.onNode(hasText("Current pane", substring = true))
        ui.onNodeWithContentDescription("Workspace browser").performClick()
        returnToTerminal.assertIsDisplayed()
        currentPane.assertDoesNotExist()

        val remaining = windows.first().copy(blocks = windows.first().blocks.drop(1))
        ui.runOnIdle {
            setState.invoke(model.activeClient, state.copy(selectedBlock = "p2", windows = listOf(remaining, windows[1])))
        }
        returnToTerminal.assertDoesNotExist()
        currentPane.assertIsDisplayed().assertTextContains("Current pane · Pane 2")
        ui.onNodeWithContentDescription("Workspace browser").assertDoesNotExist()
    }

    @Test fun twoFingerSwipeOpensTheSidebarAndTheButtonStillOpensOverview() {
        ui.runOnUiThread { model.changeWorkspaceView(WorkspaceView.OVERVIEW) }
        ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults[0]) { ConcertinaApp(model) } }
        ui.onNodeWithText("Try preview").performClick()
        val selected = hasText("Terminal") and isSelected()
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
        dismiss.assertDoesNotExist()
    }

    @Test fun noticesDismissWithoutLeavingSettings() {
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[1]) { ConcertinaApp(model) } }
        ui.onNodeWithText("Try preview").performClick()
        val menu = hasContentDescription("Workspace menu")
        ui.waitUntil(5_000) { ui.onAllNodes(menu).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(menu).performClick()
        ui.onNodeWithText("Settings").performClick()
        ui.runOnIdle { model.notificationNotice = "Tab closed" }
        ui.onNodeWithText("Tab closed").assertIsDisplayed()
        ui.onNodeWithText("Tab closed").performTouchInput { swipeRight() }
        ui.waitUntil { ui.onAllNodesWithText("Tab closed").fetchSemanticsNodes().isEmpty() }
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

    @Test fun failedOpenAndEmptySearchKeepTheBrowserUsable() {
        show(canOpenCatalog=false)
        val search=ui.onNodeWithContentDescription("Search workspace")
        search.performTextReplacement("Ubuntu infra/builds")
        ui.onNodeWithText("Deployment task").performClick()
        val notice = ui.onNodeWithText("That pane is unavailable. Refresh to update the list.").assertIsDisplayed()
        assertTrue(notice.getUnclippedBoundsInRoot().top >= search.getUnclippedBoundsInRoot().bottom)
        ui.onNodeWithContentDescription("Refresh workspace").assertIsEnabled()
        search.performTextReplacement("no-such-workspace-entry")
        ui.onNodeWithText("No matching sessions, tabs or panes").assertIsDisplayed()
        ui.onNodeWithText("Clear filter").assertDoesNotExist()
        ui.onNodeWithContentDescription("Clear search").performClick()
        ui.onNodeWithText("Work").assertDoesNotExist()
        ui.onNodeWithText("Test Mac").assertIsDisplayed()
    }

    @Test fun workingPanesUseCalmStatusWithoutIndeterminateProgressBarsAndActivityIsRemoved() {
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

    @Test fun serverContextMenuShowsConnectionDetailsWithoutExpandingTheServer() {
        var editedServer: String? = null
        show(
            current = { state.copy(
                identity = "Rex user",
                serverInfo = RexServerInfo(version = "1.0.2", platform = "darwin_arm64", apiRevision = 37),
            ) },
            onEditServer = { editedServer = it },
        )
        val server = ui.onNode(hasText(mac.label) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick))
        val menu = hasAnyAncestor(isPopup())
        server.performTouchInput { longClick() }
        for (value in listOf(mac.endpoint, "Connected", "1.0.2", "macOS · ARM64", "37", "Rex user")) {
            ui.onNode(hasText(value) and menu).assertIsDisplayed()
        }
        ui.onNode(hasText("Edit server") and menu).performClick()
        ui.runOnIdle { assertEquals(mac.id, editedServer) }
        ui.onNode(hasText(session.label) and hasClickAction()).assertDoesNotExist()
        server.performClick()
        ui.onNode(hasText(session.label) and hasClickAction()).assertIsDisplayed()
    }

    @Test fun offlineServerContextMenuOpensTheEditorAndReturnsToWorkspace() {
        loadSavedServers()
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[1]) { ConcertinaApp(model) } }
        val server = ui.onNode(hasText(linux.label) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick))
        val menu = hasAnyAncestor(isPopup())
        server.performTouchInput { longClick() }
        ui.onNode(hasText(linux.endpoint) and menu).assertIsDisplayed()
        ui.onNode(hasText("Offline") and menu).assertIsDisplayed()
        ui.onNode(hasText("Edit server") and menu).performClick()
        ui.onNodeWithText("Server URL").assertTextContains(linux.endpoint)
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
            val statuses = ui.onAllNodesWithText("Offline").assertCountEquals(profiles.size)
            profiles.forEachIndexed { index, server ->
                val status = statuses[index].assertIsDisplayed().getUnclippedBoundsInRoot()
                val url = ui.onNodeWithText(server.endpoint).assertIsDisplayed()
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
        ui.onNodeWithContentDescription("Move Ubuntu up").performClick()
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
        ui.onNodeWithContentDescription("Move Server 20 up").assertIsDisplayed()
        ui.onNodeWithContentDescription("Move Server 1 down").assertDoesNotExist()
    }

    @Test fun contextMenusReorderFullSiblingListsFromSearch() {
        val other = SessionItem("other","Other session")
        val source = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Opened from this item")
        val search = ui.onNodeWithContentDescription("Search workspace")
        show(current={ state.copy(sessions=listOf(session,other)) },
            sessions=targets + SessionTarget(mac,other))
        search.performTextReplacement("Build shell")
        ui.onNodeWithContentDescription("Session actions for Work").performClick()
        ui.onNodeWithText("Reorder sessions").performClick()
        ui.onNode(hasText("Work") and source).assertIsDisplayed()
        ui.onNodeWithContentDescription("Move Other session up").assertIsEnabled()
        ui.onNodeWithText("Done").performClick()
        ui.onNodeWithContentDescription("Tab actions for Tasks").performClick()
        ui.onNodeWithText("Reorder tabs").performClick()
        ui.onNode(hasText("Tasks") and source).assertIsDisplayed()
        ui.onNodeWithContentDescription("Move Tab 1 down").assertIsEnabled()
        ui.onNodeWithText("Done").performClick()
        ui.onNodeWithContentDescription("Pane actions for Build shell").performClick()
        ui.onNodeWithText("Reorder panes").performClick()
        val paneRow = ui.onNode(hasText("Build shell") and source).assertIsDisplayed()
        val done = ui.onNodeWithText("Done")
        assertTrue(done.getUnclippedBoundsInRoot().top - paneRow.getUnclippedBoundsInRoot().bottom >= 7.5.dp)
        ui.onNodeWithContentDescription("Move Logs down").assertIsEnabled()
        ui.onNodeWithContentDescription("Move Pane 1 down").assertDoesNotExist()
        done.performClick()
        search.assertTextContains("Build shell")
        assertNull(opened)
        assertNull(switched)
    }

    @Test fun arrowMovesKeepTheSameRowVisibleAtTheBottomOfAReorderList() {
        var ids by mutableStateOf((1..40).map { "Item $it" })
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[0]) {
            SiblingOrderSheet("Reorder panes", "Test Mac", ids.map { it to it }, "Item 1",
                onMove = { id, before ->
                    ids = requireNotNull(moveTabBefore(ids, id, before))
                    true
                }, onDismiss = {})
        } }
        val list = ui.onNode(hasScrollToIndexAction())
        val lastVisible = (1..39).last { number ->
            val action = ui.onAllNodesWithContentDescription("Move Item $number down")
            action.fetchSemanticsNodes().isNotEmpty() &&
                action[0].getUnclippedBoundsInRoot().bottom <= list.getUnclippedBoundsInRoot().bottom
        }
        val label = "Item $lastVisible"
        val down = ui.onNodeWithContentDescription("Move $label down")
        repeat(3) { offset ->
            down.assertIsDisplayed().performClick()
            assertTrue(down.getUnclippedBoundsInRoot().bottom <= list.getUnclippedBoundsInRoot().bottom)
            ui.runOnIdle { assertEquals(lastVisible + offset, ids.indexOf(label)) }
        }
    }

    @Test fun reorderArrowsDistinguishRowsWithTheSameLabel() {
        var ids by mutableStateOf(listOf("first", "second", "third"))
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[0]) {
            SiblingOrderSheet("Reorder tabs", "Test Mac", ids.map { it to "Shell" }, "second",
                onMove = { id, before ->
                    ids = requireNotNull(moveTabBefore(ids, id, before))
                    true
                }, onDismiss = {})
        } }
        ui.onNodeWithContentDescription("Move Shell down, position 1 of 3").assertIsEnabled()
        ui.onNodeWithContentDescription("Move Shell down, position 2 of 3").performClick()
        ui.runOnIdle { assertEquals(listOf("first", "third", "second"), ids) }
        val source = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Opened from this item")
        ui.onNode(hasParent(source) and hasContentDescription("Move Shell down, position 3 of 3"))
            .assertIsNotEnabled()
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
        ui.onNodeWithText("Activity").assertDoesNotExist()
    }

    @Test fun expandedSessionHeaderEnclosesItsTabsAndPanesDirectlyBeneathIt() {
        show(sessions=targets.take(1), catalog=sources.take(1))
        val header = ui.onNodeWithText("Work").getUnclippedBoundsInRoot()
        val tab = ui.onNodeWithText("Tab 1").getUnclippedBoundsInRoot()
        val tabMenu = ui.onNodeWithContentDescription("Tab actions for Tab 1").getUnclippedBoundsInRoot()
        val pane = ui.onNodeWithText("Pane 1").getUnclippedBoundsInRoot()
        assertTrue(tab.top >= header.bottom)
        assertTrue(pane.left >= header.left)
        assertTrue(pane.top > tab.bottom)
        val count = ui.onNodeWithText("· 10", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(tabMenu.left >= count.right)
        assertTrue((tabMenu.left - count.right).value < 16f)
        assertTrue((tab.bottom - tab.top).value >= 47.9f && (tabMenu.right - tabMenu.left).value >= 47.9f)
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
        assertTrue(workBounds.top > alphaBounds.bottom)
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
        assertEquals(title("Personal").left.value, title("Work").left.value, 1f)
        assertEquals(title("Work").left.value, title("Builds").left.value, 1f)
        assertTrue(title("Test Mac").left < title("Work").left)
        val siblingGap = row("Work").top - row("Personal").bottom
        val groupGap = row("Ubuntu").top - row("Builds").bottom
        assertTrue(siblingGap.value > 0 && groupGap > siblingGap)
        val add = ui.onNodeWithContentDescription("New tab in Work").getUnclippedBoundsInRoot()
        val menu = ui.onNodeWithContentDescription("Session actions for Work").getUnclippedBoundsInRoot()
        assertTrue((add.right - add.left).value >= 47.9f && menu.left >= add.right)

        ui.onNodeWithText("Builds").performClick()
        ui.onNodeWithText("Logs").performClick()
        ui.onNodeWithText("Release log").assertIsDisplayed()
        assertTrue(title("Logs").left > title("Builds").left)
        val strip = ui.onNodeWithContentDescription("Panes in Logs").getUnclippedBoundsInRoot()
        val pane = row("Release log")
        assertEquals((pane.left - strip.left).value, (strip.right - pane.right).value, 1f)
    }

    @Test fun activeSessionBadgeWrapsBeforeItBreaksTheTitle() {
        val label = "Concertina"
        var fontScale by mutableFloatStateOf(1f)
        var created = false
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                    WorkspaceSession(model, SessionTarget(mac, session.copy(label = label), SessionDetail("", 2, 6)),
                        current = true, expanded = false, hasBody = false, preview = false,
                        status = SessionRowStatus(), canCreateTab = true,
                        onNewTab = { created = true }, onReorder = null, onToggle = {}, onSelect = {},
                        modifier = Modifier.width(320.dp))
                }
            }
        }
        val title = ui.onNodeWithText(label, useUnmergedTree = true)
        val badge = ui.onNodeWithText("Active", useUnmergedTree = true)
        assertTrue(badge.getUnclippedBoundsInRoot().top < title.getUnclippedBoundsInRoot().bottom)

        ui.runOnIdle { fontScale = 2f }
        val layouts = mutableListOf<TextLayoutResult>()
        title.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(1, layouts.single().lineCount)
        assertTrue(badge.getUnclippedBoundsInRoot().top >= title.getUnclippedBoundsInRoot().bottom)
        val add = ui.onNodeWithContentDescription("New tab in $label")
        val menu = ui.onNodeWithContentDescription("Session actions for $label")
        val addBounds = add.getUnclippedBoundsInRoot()
        assertTrue(addBounds.right - addBounds.left >= 47.9.dp)
        assertTrue(menu.getUnclippedBoundsInRoot().left >= addBounds.right)
        add.performClick()
        assertTrue(created)
    }

    @Test fun largeSessionStatusWrapsBelowCountsAndKeepsActionsReachable() {
        var created = false
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.5f)) {
                ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                    WorkspaceSession(model, SessionTarget(mac, session, SessionDetail("", 12, 32)),
                        current = true, expanded = false, hasBody = false, preview = false,
                        status = SessionRowStatus(label = "5 unread updates", unread = 5), canCreateTab = true,
                        onNewTab = { created = true }, onReorder = null, onToggle = {}, onSelect = {},
                        modifier = Modifier.width(320.dp))
                }
            }
        }
        val counts = ui.onNodeWithText("12 tabs · 32 panes", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val status = ui.onNodeWithText("5 unread updates", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val add = ui.onNodeWithContentDescription("New tab in Work")
        assertTrue(status.top >= counts.bottom)
        assertTrue(status.right <= add.getUnclippedBoundsInRoot().left)
        add.performClick()
        assertTrue(created)
    }
}
