package io.github.r1x1.concertina

import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ExtraKeysButtonTest {
    @get:Rule val ui = createComposeRule()
    private val sent = mutableListOf<String>()
    private var controlled by mutableStateOf(true)
    private var target by mutableStateOf("first")
    private var downTime = 0L

    private fun fixture() {
        ui.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.BottomEnd) {
                    Box(Modifier.height(48.dp)) {
                        ExtraKeysButton(controlled, ToolbarEnterAction.SEND, target, { sent += it }, { sent += "send" })
                    }
                }
            }
        }
    }

    private fun touch(action: Int, node: SemanticsNodeInteraction) {
        val bounds = node.screenBounds()
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downTime = now
        val event = MotionEvent.obtain(downTime, now, action, bounds.exactCenterX(), bounds.exactCenterY(), 0)
        try {
            InstrumentationRegistry.getInstrumentation().sendPointerSync(event)
        } finally {
            event.recycle()
        }
    }

    private val fn get() = ui.onNodeWithContentDescription("More terminal keys")
    private val f12 get() = ui.onNodeWithContentDescription("F12")

    private fun hold() {
        touch(MotionEvent.ACTION_DOWN, fn)
        ui.waitUntil(3_000) { ui.onAllNodesWithContentDescription("F12").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun holdTracksTheFingerAndSendsOnlyTheReleasedKey() {
        fixture()
        hold()
        val home = ui.onNodeWithContentDescription("Home")
        touch(MotionEvent.ACTION_MOVE, home)
        home.assertIsSelected()
        touch(MotionEvent.ACTION_MOVE, f12)
        home.assertIsNotSelected()
        f12.assertIsSelected()
        ui.runOnIdle { assertEquals(emptyList<String>(), sent) }
        touch(MotionEvent.ACTION_UP, f12)
        f12.assertDoesNotExist()
        ui.runOnIdle { assertEquals(listOf("f12"), sent) }
    }

    @Test fun releaseOnTheOptionalEnterActionSendsIt() {
        fixture()
        hold()
        touch(MotionEvent.ACTION_UP, ui.onNodeWithText("Send prompt"))
        f12.assertDoesNotExist()
        ui.runOnIdle { assertEquals(listOf("send"), sent) }
    }

    @Test fun slidingBackToFnOrCancellingSendsNothing() {
        fixture()
        for (end in listOf(MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL)) {
            hold()
            touch(MotionEvent.ACTION_MOVE, f12)
            f12.assertIsSelected()
            touch(end, if (end == MotionEvent.ACTION_UP) fn else f12)
            f12.assertDoesNotExist()
        }
        ui.runOnIdle { assertEquals(emptyList<String>(), sent) }
    }

    @Test fun changingPaneOrLosingControlCancelsAHeldSelection() {
        fixture()
        for (changePane in listOf(true, false)) {
            hold()
            touch(MotionEvent.ACTION_MOVE, f12)
            f12.assertIsSelected()
            ui.runOnIdle { if (changePane) target = "second" else controlled = false }
            f12.assertDoesNotExist()
            touch(MotionEvent.ACTION_UP, fn)
            f12.assertDoesNotExist()
        }
        ui.runOnIdle { assertEquals(emptyList<String>(), sent) }
    }

    @Test fun quickTapKeepsTheMenuOpenForRepeatedKeys() {
        fixture()
        fn.performTouchInput { click() }
        repeat(2) { f12.performTouchInput { click() } }
        f12.assertIsDisplayed()
        ui.runOnIdle { assertEquals(listOf("f12", "f12"), sent) }
    }
}
