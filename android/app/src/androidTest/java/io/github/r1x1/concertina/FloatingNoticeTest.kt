package io.github.r1x1.concertina

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class FloatingNoticeTest {
    @get:Rule val ui = createComposeRule()

    @Test fun largeSettingsNoticeFloatsWithoutMovingContentOrCoveringBack() {
        var showNotice by mutableStateOf(false)
        var pressed = false
        var backs = 0
        val message = "Sized by another client · 93×31"
        ui.setContent {
            SettingsWindow {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    SettingsDrawer("About", "Close about", { backs++ }) {
                        if (showNotice) FloatingNotice("size", timeout = null) {
                            NoticeLine(message) { TextButton(onClick = { pressed = true }) { Text("Take over") } }
                        }
                        Box(Modifier.fillMaxSize().testTag("settings-viewport")) {
                            Text("Concertina", Modifier.testTag("page-title"))
                        }
                    }
                }
            }
        }
        val page = ui.onNodeWithTag("settings-viewport")
        val title = ui.onNodeWithTag("page-title")
        val pageBounds = page.getUnclippedBoundsInRoot()
        val titleBounds = title.getUnclippedBoundsInRoot()
        ui.runOnIdle { showNotice = true }
        val text = ui.onNodeWithText(message).assertIsDisplayed().getUnclippedBoundsInRoot()
        val action = ui.onNodeWithText("Take over").assertIsDisplayed()
        val actionBounds = action.getUnclippedBoundsInRoot()
        val card = ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).getUnclippedBoundsInRoot()
        assertTrue(actionBounds.top >= text.bottom)
        assertEquals(pageBounds, page.getUnclippedBoundsInRoot())
        assertEquals(titleBounds, title.getUnclippedBoundsInRoot())
        assertTrue(card.top > titleBounds.bottom && card.bottom <= pageBounds.bottom)
        action.performTouchInput { click() }
        ui.onNodeWithContentDescription("Close about").performTouchInput { click() }
        ui.runOnIdle {
            assertTrue(pressed)
            assertEquals(1, backs)
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Test fun settingsNoticeStaysAboveImeWithoutResizingTheEditor() {
        var showNotice by mutableStateOf(false)
        var imeSettled by mutableStateOf(false)
        var endpoint by mutableStateOf("")
        ui.setContent {
            SettingsDrawer("Add server", "Close server editor", {}) {
                val density = LocalDensity.current
                val ime = WindowInsets.ime.getBottom(density)
                val target = WindowInsets.imeAnimationTarget.getBottom(density)
                SideEffect { imeSettled = ime > 0 && ime == target }
                Box(Modifier.fillMaxSize().testTag("settings-viewport")) {
                    OutlinedTextField(endpoint, { endpoint = it }, label = { Text("Server URL") })
                    if (showNotice) FloatingNotice("validation", timeout = null) {
                        NoticeLine("Connection interrupted")
                    }
                }
            }
        }
        val page = ui.onNodeWithTag("settings-viewport")
        val withoutKeyboard = page.getUnclippedBoundsInRoot()
        ui.onNodeWithText("Server URL").performTouchInput { click() }
        ui.waitUntil(7_000) { imeSettled }
        val withKeyboard = page.getUnclippedBoundsInRoot()
        assertTrue(withKeyboard.bottom < withoutKeyboard.bottom)
        ui.runOnIdle { showNotice = true }
        val card = ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
        assertTrue(card.assertIsDisplayed().getUnclippedBoundsInRoot().bottom <= withKeyboard.bottom)
        assertEquals(withKeyboard, page.getUnclippedBoundsInRoot())
        ui.onNodeWithText("Server URL").assertIsFocused().performTextInput("https://studio.example")
        ui.onNodeWithText("https://studio.example").assertIsDisplayed()
    }

    @Test fun workspaceAndTerminalKeepOneActionableNoticeBelowTheirNavigation() {
        val inWorkspace = mutableStateOf(true)
        var showSearchNotice by mutableStateOf(false)
        var actions = 0
        ui.setContent {
            MaterialTheme {
                FloatingNoticeLayer {
                    FloatingNotice("reconnect", timeout = null) {
                        NoticeLine("Connection interrupted") {
                            TextButton(onClick = { actions++ }) { Text("Retry") }
                        }
                    }
                    if (inWorkspace.value) {
                        Column(Modifier.fillMaxWidth()) {
                            Spacer(Modifier.height(96.dp))
                            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                                WorkspaceSearch("", {}, Modifier.fillMaxWidth().testTag("search-surface"))
                            }
                            ContentNoticeHost(Modifier.fillMaxWidth(), fullWidth = true)
                            InlineNotices {
                                if (showSearchNotice) MessageNotice("Some terminal details are unavailable.")
                            }
                        }
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            TextButton(onClick = { actions++ }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                                Text("Terminal actions")
                            }
                            Box(Modifier.weight(1f).fillMaxWidth().testTag("terminal-area")) {
                                Text("Terminal", Modifier.align(Alignment.Center))
                                ContentNoticeHost(Modifier.align(Alignment.TopCenter))
                            }
                        }
                    }
                }
            }
        }
        val search = ui.onNodeWithContentDescription("Search workspace").assertIsDisplayed()
        val notice = ui.onNodeWithText("Connection interrupted")
        val card = ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
        ui.onAllNodesWithText("Connection interrupted").assertCountEquals(1)
        val inlineBounds = notice.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(inlineBounds.top >= search.getUnclippedBoundsInRoot().bottom)
        val searchBounds = ui.onNodeWithTag("search-surface").getUnclippedBoundsInRoot()
        val inlineCard = card.getUnclippedBoundsInRoot()
        assertEquals(searchBounds.left.value, inlineCard.left.value, .5f)
        assertEquals(searchBounds.right.value, inlineCard.right.value, .5f)
        assertEquals(4f, (inlineCard.top - searchBounds.bottom).value, .5f)
        ui.runOnIdle { showSearchNotice = true }
        val localCard = ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
            .assertCountEquals(2).onLast().getUnclippedBoundsInRoot()
        assertEquals(inlineCard.left, localCard.left)
        assertEquals(inlineCard.right, localCard.right)
        assertEquals(8f, (localCard.top - inlineCard.bottom).value, .5f)
        ui.onNodeWithText("Retry").assertIsEnabled().performClick()
        ui.runOnIdle {
            assertEquals(1, actions)
            inWorkspace.value = false
        }

        ui.onNodeWithText("Terminal").assertIsDisplayed()
        search.assertDoesNotExist()
        ui.onNodeWithText("Some terminal details are unavailable.").assertDoesNotExist()
        ui.onAllNodesWithText("Connection interrupted").assertCountEquals(1)
        assertTrue(notice.assertIsDisplayed().getUnclippedBoundsInRoot().top < inlineBounds.top)
        val header = ui.onNodeWithText("Terminal actions")
        val beforeTap = ui.onNodeWithTag("terminal-area").getUnclippedBoundsInRoot()
        assertTrue(card.getUnclippedBoundsInRoot().top >= beforeTap.top)
        header.performTouchInput { click() }
        val floatingCard = card.getUnclippedBoundsInRoot()
        assertEquals(minOf(360.dp, inlineCard.right - inlineCard.left).value, (floatingCard.right - floatingCard.left).value, 1f)
        ui.onNodeWithText("Retry").performClick()
        ui.runOnIdle { assertEquals(3, actions) }
    }

    @Test fun browserOnlyAnnouncesClosesWithUndoAndDoesNotReplayPlainCloses() {
        var browsing by mutableStateOf(true)
        var close by mutableStateOf(UndoTerminalClose(1L, tab = false))
        ui.setContent {
            MaterialTheme {
                FloatingNoticeLayer {
                    CloseNotice(AppState(phase = "connected", recentClose = close,
                        undoClose = close.takeIf { it.serial == 2L }), true, {}, browsing = browsing)
                }
            }
        }
        ui.onNodeWithText("Pane closed").assertDoesNotExist()
        ui.runOnIdle { close = UndoTerminalClose(2L, tab = false) }
        ui.onNodeWithText("Undo").assertIsDisplayed()
        ui.runOnIdle { close = UndoTerminalClose(3L, tab = true) }
        ui.onNodeWithText("Undo").assertDoesNotExist()
        ui.onNodeWithText("Tab closed").assertDoesNotExist()
        ui.runOnIdle { browsing = false }
        ui.onNodeWithText("Tab closed").assertDoesNotExist()
    }

    @Test fun closingATabReplacesThePaneUndoActionWithAPlainNotice() {
        val pane = UndoTerminalClose(1L, tab = false)
        var recentClose by mutableStateOf(pane)
        ui.setContent {
            MaterialTheme {
                FloatingNoticeLayer {
                    CloseNotice(AppState(phase = "connected", supportsUndoClose = true,
                        recentClose = recentClose, undoClose = pane), ready = true, onUndo = {})
                }
            }
        }
        ui.onNodeWithText("Undo").assertIsDisplayed()
        ui.runOnIdle { recentClose = UndoTerminalClose(2L, tab = true) }
        ui.onNodeWithText("Tab closed").assertIsDisplayed()
        ui.onNodeWithText("Undo").assertDoesNotExist()
    }

    @Test fun undoTargetsOnlyTheLatestPaneClose() {
        val serial = mutableIntStateOf(1)
        var undone = 0L
        ui.setContent {
            MaterialTheme {
                FloatingNoticeLayer {
                    val undo = UndoTerminalClose(serial.intValue.toLong(), tab = false)
                    CloseNotice(AppState(phase = "connected", supportsUndoClose = true, recentClose = undo, undoClose = undo),
                        ready = true, onUndo = { undone = it })
                }
            }
        }
        ui.onNodeWithText("Pane closed").assertIsDisplayed()
        ui.runOnIdle { serial.intValue++ }
        ui.onNodeWithText("Undo").performClick()
        ui.runOnIdle { assertEquals(2L, undone) }
    }

    @Test fun closingWorkspaceDrawerKeepsOnePaneCloseNotice() {
        var workspaceOpen by mutableStateOf(true)
        var recentClose by mutableStateOf<UndoTerminalClose?>(null)
        var undone = 0L
        ui.setContent {
            MaterialTheme {
                FloatingNoticeLayer {
                    CloseNotice(AppState(phase = "connected", recentClose = recentClose, supportsUndoClose = true, undoClose = recentClose),
                        ready = true, onUndo = { undone = it })
                    WorkspaceDrawer(workspaceOpen, gesturesEnabled = false, onOpen = {}, pane = {
                        if (!workspaceOpen) ContentNoticeHost()
                    }) {
                        ContentNoticeHost(Modifier.fillMaxWidth(), fullWidth = true)
                        Text("Workspace")
                    }
                }
            }
        }
        ui.onNodeWithText("Workspace").assertIsDisplayed()
        ui.mainClock.autoAdvance = false
        ui.runOnIdle {
            recentClose = UndoTerminalClose(1L, tab = false)
            workspaceOpen = false
        }
        ui.mainClock.advanceTimeBy(NavigationMillis / 2L)
        ui.onNodeWithText("Workspace").assertExists()
        ui.onAllNodesWithText("Pane closed").assertCountEquals(1)

        ui.mainClock.advanceTimeBy(NavigationMillis.toLong() + 32)
        ui.onNodeWithText("Workspace").assertDoesNotExist()
        ui.onAllNodesWithText("Pane closed").assertCountEquals(1)
        ui.onNodeWithText("Undo").assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals(1L, undone) }
    }

    @Test fun repeatedClosesFloatAboveTheSameWorkspaceAndDismissIndependently() {
        val serial = mutableIntStateOf(0)
        ui.setContent {
            MaterialTheme {
                FloatingNoticeLayer {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Workspace") }
                    if (serial.intValue > 0) CloseNotice(
                        AppState(phase = "connected", recentClose = UndoTerminalClose(serial.intValue.toLong(), tab = false)),
                        ready = true, onUndo = { error("Legacy close offered Undo") },
                    )
                }
            }
        }
        val workspace = ui.onNodeWithText("Workspace")
        val bounds = workspace.getUnclippedBoundsInRoot()
        val notice = ui.onNodeWithText("Pane closed")
        ui.mainClock.autoAdvance = false
        fun closePane() {
            ui.runOnIdle { serial.intValue++ }
            ui.mainClock.advanceTimeBy(300)
            notice.assertIsDisplayed()
            assertTrue(notice.getUnclippedBoundsInRoot().bottom < bounds.top)
            assertEquals(bounds, workspace.getUnclippedBoundsInRoot())
        }
        closePane()
        notice.performTouchInput { swipeRight() }
        ui.mainClock.advanceTimeBy(300)
        notice.assertDoesNotExist()
        closePane()
        notice.performTouchInput { swipeLeft() }
        ui.mainClock.advanceTimeBy(300)
        notice.assertDoesNotExist()
        closePane()
        ui.mainClock.advanceTimeBy(11_000)
        notice.assertDoesNotExist()
        assertEquals(bounds, workspace.getUnclippedBoundsInRoot())
    }
}
