package io.github.r1x1.concertina

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class FloatingNoticeTest {
    @get:Rule val ui = createComposeRule()

    @Test fun undoTargetsOnlyTheLatestClose() {
        val serial = mutableIntStateOf(1)
        var undone = 0L
        ui.setContent {
            MaterialTheme {
                FloatingNoticeLayer {
                    val undo = UndoTerminalClose(serial.intValue.toLong(), tab = true)
                    CloseNotice(AppState(phase = "connected", supportsUndoClose = true, undoClose = undo),
                        ready = true, onUndo = { undone = it })
                }
            }
        }
        ui.onNodeWithText("Tab closed").assertIsDisplayed()
        ui.runOnIdle { serial.intValue++ }
        ui.onNodeWithText("Undo").performClick()
        ui.runOnIdle { assertEquals(2L, undone) }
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
