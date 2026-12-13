package io.github.r1x1.concertina

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WorkspaceDrawerTest {
    @get:Rule val ui = createComposeRule()

    @Test fun twoFingersOpenTheWorkspaceWithoutSwitchingOrTappingTheTerminal() {
        var opens = 0
        val steps = mutableListOf<Int>()
        var taps = 0
        ui.setContent {
            WorkspaceDrawer(open = false, gesturesEnabled = true, onOpen = { opens++ }, pane = { swipe ->
                AndroidView(factory = { context -> TerminalView(context).apply {
                    interactive = true
                    onActivate = { taps++ }
                    onPaneSwipe = { steps += it }
                } }, modifier = swipe.fillMaxSize().testTag("terminal"))
            }) {}
        }
        val terminal = ui.onNodeWithTag("terminal")
        terminal.performTouchInput { swipeRight() }
        ui.runOnIdle { assertEquals(listOf(-1), steps); assertEquals(0, opens) }
        fun fingers(dx: Float, dy: Float, secondDx: Float = dx, third: Boolean = false) {
            terminal.performTouchInput {
                val first = percentOffset(.5f, .4f)
                val second = percentOffset(.5f, .6f)
                down(0, first)
                down(1, second)
                if (third) down(2, percentOffset(.5f, .5f))
                updatePointerTo(0, first + Offset(width * dx, height * dy))
                updatePointerTo(1, second + Offset(width * secondDx, height * dy))
                move()
                if (third) up(2)
                up(0)
                up(1)
            }
        }
        fingers(-.35f, 0f)
        fingers(0f, .25f)
        fingers(.35f, 0f, secondDx = -.35f)
        fingers(.35f, 0f, secondDx = 0f)
        fingers(.35f, 0f, third = true)
        ui.runOnIdle { assertEquals(0, opens) }
        fingers(.35f, .01f)
        ui.runOnIdle { assertEquals(1, opens); assertEquals(listOf(-1), steps); assertEquals(0, taps) }
    }

    @Test fun sidebarEdgeTracksBothFingersAndRetractsAfterAReversedPull() {
        var opens = 0
        ui.setContent {
            WorkspaceDrawer(open = false, gesturesEnabled = true, onOpen = { opens++ },
                pane = { swipe -> Box(swipe.fillMaxSize().testTag("pane")) }) {
                Box(Modifier.fillMaxSize().testTag("workspace"))
            }
        }
        val pane = ui.onNodeWithTag("pane")
        val drawer = ui.onNodeWithTag("workspace")
        pane.performTouchInput {
            down(0, percentOffset(.1f, .4f))
            down(1, percentOffset(.1f, .6f))
        }
        fun pullTo(distance: Int) {
            pane.performTouchInput {
                val move = Offset(distance.dp.toPx(), 0f)
                updatePointerTo(0, percentOffset(.1f, .4f) + move)
                updatePointerTo(1, percentOffset(.1f, .6f) + move)
                move()
            }
            val node = drawer.fetchSemanticsNode()
            assertEquals(with(ui.density) { distance.dp.toPx() }, node.positionInRoot.x + node.size.width, 1f)
            ui.runOnIdle { assertEquals(0, opens) }
        }
        pullTo(32)
        pullTo(100)
        pullTo(24)
        pane.performTouchInput { up(0); up(1) }
        drawer.assertDoesNotExist()
        ui.runOnIdle { assertEquals(0, opens) }
    }

    @Test fun workspaceSlidesOverThePaneAndBackOutToTheLeft() {
        val open = mutableStateOf(false)
        ui.setContent {
            WorkspaceDrawer(open.value, gesturesEnabled = true, onOpen = { open.value = true },
                pane = { swipe -> Box(swipe.fillMaxSize().testTag("pane")) }) {
                Box(Modifier.fillMaxSize().testTag("workspace"))
            }
        }
        ui.mainClock.autoAdvance = false
        val pane = ui.onNodeWithTag("pane")
        val width = pane.fetchSemanticsNode().size.width
        val drawer = ui.onNodeWithTag("workspace")
        ui.runOnIdle { open.value = true }
        ui.mainClock.advanceTimeBy(NavigationMillis / 2L)
        fun partway() {
            val x = drawer.fetchSemanticsNode().positionInRoot.x
            assertTrue("Drawer x = $x, width = $width", x > -width && x < 0f)
            assertEquals(0f, pane.fetchSemanticsNode().positionInRoot.x, 0.5f)
        }
        partway()
        ui.mainClock.advanceTimeBy(NavigationMillis.toLong() + 32)
        assertEquals(0f, drawer.fetchSemanticsNode().positionInRoot.x, 0.5f)
        pane.assertDoesNotExist()
        ui.runOnIdle { open.value = false }
        ui.mainClock.advanceTimeBy(NavigationMillis / 2L)
        partway()
        ui.mainClock.advanceTimeBy(NavigationMillis.toLong() + 32)
        drawer.assertDoesNotExist()
        pane.assertIsDisplayed()
    }
}
