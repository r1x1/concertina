package io.github.r1x1.concertina

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class PaneMotionTest {
    @get:Rule val ui = createComposeRule(effectContext = object : MotionDurationScale {
        override val scaleFactor = 0f
    })

    @Test fun cancelledAndCompletedSwipesWithAnimationsOff() {
        val scope = CoroutineScope(Job() + Dispatchers.Main.immediate)
        val app = ApplicationProvider.getApplicationContext<Application>()
        val client = ui.runOnIdle { RexConnection(app, scope, "") }
        val panes = listOf("preview", "neighbor")
        val selected = mutableStateOf("preview")
        var mounted: TerminalView? = null
        try {
            ui.runOnIdle { client.preview() }
            ui.setContent {
                MaterialTheme {
                    Box(Modifier.fillMaxSize().testTag("pane")) {
                        FocusedPane(client, AppState(phase = "preview"), selected.value, 10f,
                            false, true, false, { _, _ -> false }, { false }, {}, { mounted = it },
                            onSwipe = { selected.value = panes[Math.floorMod(panes.indexOf(selected.value) + it, panes.size)] },
                            tabs = panes.mapIndexed { index, id ->
                                SwipeTab(id, id, index, panes.size, listOf(SwipePane(id, id, ProgramIdentity.Terminal)))
                            })
                    }
                }
            }
            ui.waitUntil(5000) { mounted?.screen != null }
            val initial = ui.runOnIdle { mounted }
            ui.onNodeWithTag("pane").performTouchInput {
                down(center)
                moveTo(Offset(width * .25f, center.y))
                cancel()
            }
            ui.runOnIdle {
                assertEquals("preview", selected.value)
                assertSame(initial, mounted)
            }
            ui.onNodeWithTag("pane").performTouchInput { swipeLeft() }
            ui.runOnIdle {
                assertEquals("neighbor", selected.value)
                assertNotSame(initial, mounted)
                assertTrue(mounted?.interactive == true)
            }
        } finally {
            ui.runOnIdle { client.close(); scope.cancel() }
        }
    }

    @Test fun swipingPastTabEdgeCrossesIntoAdjacentTabWithoutCyclingAtSessionEnds() {
        val scope = CoroutineScope(Job() + Dispatchers.Main.immediate)
        val app = ApplicationProvider.getApplicationContext<Application>()
        val client = ui.runOnIdle { RexConnection(app, scope, "") }
        val tabs = listOf(
            SwipeTab("t1", "Code", 0, 2, listOf(SwipePane("preview", "Shell", ProgramIdentity.Terminal),
                SwipePane("editor", "Editor", ProgramIdentity.Terminal))),
            SwipeTab("t2", "Server", 1, 2, listOf(SwipePane("server-1", "Logs", ProgramIdentity.Terminal))),
        )
        val selected = mutableStateOf("preview")
        var mounted: TerminalView? = null
        try {
            ui.runOnIdle { client.preview() }
            ui.setContent {
                MaterialTheme {
                    Box(Modifier.fillMaxSize().testTag("pane")) {
                        FocusedPane(
                            client, AppState(phase = "preview"), selected.value, 10f,
                            false, true, false, { _, _ -> false }, { false }, {}, { mounted = it },
                            onSwipe = {},
                            tabs = tabs,
                            onOpenPane = { id -> selected.value = id; true },
                        )
                    }
                }
            }
            ui.waitUntil(5000) { mounted?.screen != null }
            // Swiping right at the first pane of the first tab must not cycle.
            ui.onNodeWithTag("pane").performTouchInput { swipeRight() }
            ui.runOnIdle { assertEquals("preview", selected.value) }

            // Swiping left crosses from Tab 1 into Tab 2 and shows the tab arrival banner.
            ui.onNodeWithTag("pane").performTouchInput { swipeLeft() }
            ui.runOnIdle { assertEquals("server-1", selected.value) }
            ui.onNodeWithContentDescription("Switched to tab Server").assertExists()
        } finally {
            ui.runOnIdle { client.close(); scope.cancel() }
        }
    }
}
