package io.github.r1x1.concertina
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConnectionChromeTest {
    @get:Rule val ui=createComposeRule()
    @Test fun takeoverStaysWithThePaneAndRespectsDismissalAcrossSidebarVisits() {
        val browsing = mutableStateOf(true)
        ui.setContent {
            MaterialTheme {
                FloatingNoticeLayer {
                    WorkspaceDrawer(open = browsing.value, sidebar = true, gesturesEnabled = false, onOpen = {}, pane = {
                        OtherOwnerNotice("b", true, true, null, {}, showingPane = !browsing.value)
                        if (!browsing.value) ContentNoticeHost()
                    }) { ContentNoticeHost(fullWidth = true) }
                }
            }
        }
        val takeover = ui.onNodeWithText("Take over")
        ui.mainClock.advanceTimeBy(500)
        takeover.assertDoesNotExist()
        ui.runOnIdle { browsing.value = false }
        takeover.assertIsDisplayed()
        ui.onNodeWithText("Sized for another screen").performTouchInput { swipeRight() }
        takeover.assertDoesNotExist()
        ui.runOnIdle { browsing.value = true }
        ui.runOnIdle { browsing.value = false }
        ui.mainClock.advanceTimeBy(500)
        takeover.assertDoesNotExist()
    }
    @Test fun takeoverNoticeIsContextualAndDisappearsWhenTheOtherOwnerLeaves() {
        val other=mutableStateOf(true);var takes=0
        ui.setContent {MaterialTheme {OtherOwnerNotice("b",other.value,true,67 to 25,{takes++})}}
        ui.mainClock.autoAdvance=false;ui.mainClock.advanceTimeBy(450)
        ui.onNodeWithText("Sized for another screen").assertIsDisplayed()
        ui.onNodeWithText("67×25 · Reflow to fit this phone").assertIsDisplayed()
        ui.onNodeWithText("Take over").performClick();ui.runOnIdle {assertEquals(1,takes);other.value=false}
        ui.mainClock.advanceTimeByFrame();ui.onNodeWithText("Take over").assertDoesNotExist()
    }
    @Test fun cancelledOwnershipNoticeDoesNotResurrectAfterItsDelay() {
        val other=mutableStateOf(true)
        ui.setContent {MaterialTheme {OtherOwnerNotice("b",other.value,true,67 to 25,{})}}
        ui.mainClock.autoAdvance=false;ui.mainClock.advanceTimeBy(100);ui.runOnIdle {other.value=false}
        ui.mainClock.advanceTimeBy(1000);ui.onNodeWithText("Take over").assertDoesNotExist()
    }
    private fun pane(kind: RecoveryKind) = RecoveryPane(
        kind, "Studio", "Atlas", "Shell", "~/src/atlas", 1000L, 0L, false, "",
    )

    @Test fun recoveryKeepsTheConnectedHeaderHeightAndTitlePosition() {
        var recovery by mutableStateOf<RecoveryKind?>(RecoveryKind.COLD)
        ui.setContent { MaterialTheme {
            Column(Modifier.widthIn(max = 360.dp)) {
                val kind = recovery
                if (kind != null) {
                    RecoveryHeader(pane(kind), onWorkspace = {})
                } else {
                    PaneStatusBar("Shell", ProgramIdentity.Terminal, null, "connected", true, true, true,
                        directory = "~/src/atlas", onBrowser = {}, onNewTab = {}, onMenu = {}, onOverview = {})
                }
                Box(Modifier.fillMaxSize().testTag("viewport"))
            }
        } }
        fun bounds() = listOf(
            ui.onNodeWithTag("viewport").getUnclippedBoundsInRoot(),
            ui.onNodeWithContentDescription("Workspace browser").getUnclippedBoundsInRoot(),
            ui.onNodeWithText("Shell", useUnmergedTree = true).getUnclippedBoundsInRoot(),
        )
        val cold = bounds()
        ui.runOnIdle { recovery = RecoveryKind.RECONNECTING }
        assertEquals(cold, bounds())
        ui.runOnIdle { recovery = null }
        assertEquals(cold, bounds())
    }

    @Test fun pausedPaneOffersRetryWhileWaitingAndWhenRetriesStop() {
        var state by mutableStateOf(pane(RecoveryKind.OFFLINE))
        var retries = 0
        var workspace = 0
        ui.setContent { MaterialTheme {
            RecoveryScreen(state, null, 14f, { workspace++ }, { retries++ }, {})
        } }
        ui.onNodeWithText("Waiting for network").assertIsDisplayed()
        ui.onNodeWithText("Input paused").assertIsDisplayed()
        ui.onNodeWithText("Allow local network access").assertDoesNotExist()
        ui.onNodeWithText("Retry now").assertDoesNotExist()
        ui.onNodeWithText("Workspace").performClick()
        ui.runOnIdle {
            assertEquals(1, workspace)
            state = pane(RecoveryKind.WAITING).copy(retryAt = System.currentTimeMillis() + 15000)
        }
        ui.onNodeWithText("Can’t reach Studio").assertIsDisplayed()
        ui.onNodeWithText("Reconnecting to Studio").assertDoesNotExist()
        ui.onNodeWithText("Retry now").performClick()
        ui.runOnIdle { assertEquals(1, retries); state = state.copy(uncertain = true) }
        ui.onNodeWithText("Your last input may have reached Studio. It won’t be resent.").assertIsDisplayed()
        ui.onNodeWithText("Reconnect").performClick()
        ui.runOnIdle { assertEquals(2, retries); state = state.copy(kind = RecoveryKind.RECONNECTING, retryAt = 0) }
        ui.onNodeWithText("Reconnecting to Studio").assertIsDisplayed()
        ui.onNodeWithText("Trying to reach the server now…").assertIsDisplayed()
        ui.onNodeWithText("Reconnect").assertDoesNotExist()
        ui.runOnIdle { state = pane(RecoveryKind.SERVER_OFFLINE) }
        ui.onNodeWithText("Server offline").assertIsDisplayed()
        ui.onNodeWithText("Retry now").performClick()
        ui.runOnIdle { assertEquals(3, retries) }
    }

    @Test fun quickRestoreKeepsPaneBoundsAndBlocksShortcutsUntilThePhoneGridReturns() {
        val frame = TerminalScreen(40, 24, 2, 3, -1, 0, emptyList())
        val phone = TerminalDisplayLayout(hasScreen = true, columns = 40, rows = 24)
        var layout by mutableStateOf(phone)
        var recovery by mutableStateOf<RecoveryKind?>(null)
        var controlled by mutableStateOf(true)
        var taps = 0
        ui.mainClock.autoAdvance = false
        ui.setContent { MaterialTheme {
            val held = rememberRestoringFrame(recovery, frame, recovery == null, controlled, layout)
            val restoring = held != null
            Column {
                PaneStatusBar("Shell", ProgramIdentity.Terminal, null, if (restoring) "paused" else "connected",
                    true, !restoring, controlled, directory = "~/src/atlas", onBrowser = {}, onNewTab = {},
                    onMenu = null, restoring = restoring, onOverview = if (restoring) null else ({}))
                PaneBody(Modifier, restoring, terminal = {
                    Box(Modifier.fillMaxSize().testTag("viewport")) {
                        if (held != null) FocusedPanePreview(held, 14f, false)
                    }
                }, overview = {}, toolbar = {
                    Text("Shortcut", Modifier.fillMaxWidth().height(96.dp).clickable { taps++ })
                })
            }
        } }
        fun viewport() = ui.onNodeWithTag("viewport", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val before = viewport()
        ui.runOnIdle { recovery = RecoveryKind.RESTORING; controlled = false }
        ui.mainClock.advanceTimeBy(300)
        assertEquals(before, viewport())
        ui.onNodeWithText("Shortcut").assertDoesNotExist()
        ui.onNode(hasSetTextAction()).assertDoesNotExist()
        val cover = ui.onNodeWithContentDescription("Restoring terminal. Input paused")
        cover.performTouchInput { click(bottomCenter - Offset(0f, 10f)) }
        ui.runOnIdle {
            assertEquals(0, taps)
            recovery = null
            layout = phone.copy(columns = 80)
        }
        ui.mainClock.advanceTimeBy(80)
        cover.assertIsDisplayed()
        ui.runOnIdle { controlled = true }
        ui.mainClock.advanceTimeBy(80)
        cover.assertIsDisplayed()
        ui.runOnIdle { layout = phone }
        ui.mainClock.advanceTimeByFrame()
        cover.assertDoesNotExist()
        assertEquals(before, viewport())
        ui.onNodeWithText("Shortcut").performClick()
        ui.runOnIdle { assertEquals(1, taps) }
    }

    @Test fun onlyForegroundTimeCountsTowardTheRecoveryPanel() {
        val frame = TerminalScreen(80, 24, 2, 3, -1, 0, emptyList())
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        ui.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.CREATED }
        var kind by mutableStateOf<RecoveryKind?>(RecoveryKind.RESTORING)
        ui.mainClock.autoAdvance = false
        ui.setContent { CompositionLocalProvider(LocalLifecycleOwner provides owner) {
            val recovery = kind
            val held = rememberRestoringFrame(recovery, frame, recovery == null, false, TerminalDisplayLayout())
            when {
                held != null -> Text("Frozen")
                recovery == null -> Text("Live")
                else -> RecoveryScreen(pane(recovery), frame, 14f, {}, {}, {})
            }
        } }
        ui.mainClock.advanceTimeBy(2_000)
        ui.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        ui.mainClock.advanceTimeBy(300)
        ui.onNodeWithText("Frozen").assertIsDisplayed()
        ui.runOnIdle { kind = null }
        ui.mainClock.advanceTimeBy(400)
        ui.onNodeWithText("Live").assertIsDisplayed()
        ui.runOnIdle { kind = RecoveryKind.RESTORING }
        ui.mainClock.advanceTimeBy(1_000)
        ui.onNodeWithText("Frozen").assertIsDisplayed()
        ui.onNodeWithText("Last update", substring = true).assertDoesNotExist()
        ui.mainClock.advanceTimeBy(300)
        ui.onNodeWithText("Reconnecting to Studio").assertIsDisplayed()
        ui.onNodeWithText("Workspace").assertIsDisplayed()
        ui.runOnIdle { kind = RecoveryKind.OFFLINE }
        ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithText("Waiting for network").assertIsDisplayed()
        ui.runOnIdle { kind = RecoveryKind.RESTORING }
        ui.mainClock.advanceTimeBy(300)
        ui.onNodeWithText("Reconnecting to Studio").assertIsDisplayed()
    }

    @Test fun coldStartEndedAndNewSessionKeepThePreviousPaneHidden() {
        var state by mutableStateOf(pane(RecoveryKind.COLD))
        val frame = TerminalScreen(80, 24, 2, 3, -1, 0, emptyList())
        ui.setContent { MaterialTheme {
            RecoveryScreen(state, frame, 14f, {}, {}, { state = pane(RecoveryKind.NEW_SESSION) })
        } }
        ui.onNodeWithText("Connecting to Studio").assertIsDisplayed()
        ui.onNodeWithText("Opening your last session, Atlas.").assertIsDisplayed()
        ui.onNodeWithText("Last update", substring = true).assertDoesNotExist()
        ui.runOnIdle { state = pane(RecoveryKind.ENDED) }
        ui.onNodeWithText("Input off").assertIsDisplayed()
        ui.onNodeWithText("New session").performClick()
        ui.onNodeWithText("Starting a session").assertIsDisplayed()
        ui.onNodeWithText("Atlas", substring = true).assertDoesNotExist()
        ui.onNodeWithText("Last update", substring = true).assertDoesNotExist()
    }

    @Test fun unconfirmedInputWarningStaysUntilDismissed() {
        var show by mutableStateOf(true)
        ui.setContent { MaterialTheme {
            if (show) UnconfirmedInputNotice { show = false }
        } }
        ui.mainClock.advanceTimeBy(15000)
        ui.onNodeWithText("Last input unconfirmed").assertIsDisplayed()
        ui.onNodeWithContentDescription("Dismiss").performClick()
        ui.onNodeWithText("Last input unconfirmed").assertDoesNotExist()
    }
}
