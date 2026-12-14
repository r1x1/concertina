package io.github.r1x1.concertina

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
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

    @Test fun slowSessionSwitchAnnouncesArrivalAfterTheAnimationEnds() {
        val scope = CoroutineScope(Job() + Dispatchers.Main.immediate)
        val app = ApplicationProvider.getApplicationContext<Application>()
        val client = ui.runOnIdle { RexConnection(app, scope, "") }
        val transition = mutableStateOf<TerminalTransition?>(TerminalTransition(TerminalChange(TerminalMove.SESSION, 0), null))
        val tabs = mutableStateOf(emptyList<SwipeTab>())
        try {
            ui.setContent {
                MaterialTheme {
                    FocusedPane(client, AppState(selectedSession = "release"), "logs", 10f,
                        false, true, false, { _, _ -> false }, { false }, {}, {}, onSwipe = {},
                        tabs = tabs.value, transition = transition.value,
                        swipeSession = SwipeSession("release", "Release", 1, 2))
                }
            }
            ui.runOnIdle { transition.value = null }
            ui.onNodeWithContentDescription("Switched to session Release").assertDoesNotExist()
            ui.runOnIdle {
                tabs.value = listOf(SwipeTab("services", "Services", 0, 1,
                    listOf(SwipePane("logs", "Logs", ProgramIdentity.Terminal))))
            }
            ui.onNodeWithContentDescription("Switched to session Release").assertIsDisplayed()
        } finally {
            ui.runOnIdle { client.close(); scope.cancel() }
        }
    }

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

    @Test fun curvedSessionPullWorksOnLoadingAndLivePages() {
        val scope = CoroutineScope(Job() + Dispatchers.Main.immediate)
        val client = ui.runOnIdle { RexConnection(ApplicationProvider.getApplicationContext(), scope, "") }
        fun tab(id: String) = SwipeTab(id, id, 0, 1, listOf(SwipePane(id, id, ProgramIdentity.Terminal)))
        val previous = tab("other")
        val neighbor = SwipeNeighbor(previous.panes.single(), previous, 0, true,
            SwipeSession("one", "One", 0, 2), crossesSession = true, sessionStep = -1)
        val opened = mutableListOf<SwipeNeighbor>()
        var mounted: TerminalView? = null
        try {
            ui.setContent {
                MaterialTheme {
                    FocusedPane(client, AppState(phase = "preview", selectedSession = "two"), "preview", 10f,
                        false, true, false, { _, _ -> false }, { false }, {}, { mounted = it },
                        onSwipe = {}, tabs = listOf(tab("preview")),
                        adjacentSession = { step -> neighbor.takeIf { step == -1 } },
                        onOpenSwipe = { opened.add(it) })
                }
            }
            fun pull() = ui.onRoot().performTouchInput {
                val start = Offset(width * .2f, center.y)
                down(start)
                // The recorded thumb path initially travels up, then arcs to the right.
                for ((x, y) in listOf(10 to -17, 19 to -27, 38 to -41, 64 to -38, 101 to -23, 147 to 4, 190 to 48)) {
                    moveTo(start + Offset(x.dp.toPx(), y.dp.toPx()), 16)
                }
                up()
            }
            ui.runOnIdle { assertNull(mounted) }
            pull()
            ui.runOnIdle { client.preview() }
            ui.waitUntil(5000) { mounted?.screen != null }
            pull()
            ui.runOnIdle { assertEquals(listOf(neighbor, neighbor), opened) }
        } finally {
            ui.runOnIdle { client.close(); scope.cancel() }
        }
    }

    @Test fun anotherSwipeCanStartOnTheExposedCardWhileTheTerminalIsLive() {
        val scope = CoroutineScope(Job() + Dispatchers.Main.immediate)
        val client = ui.runOnIdle { RexConnection(ApplicationProvider.getApplicationContext(), scope, "") }
        lateinit var motion: PaneSwipe
        val tabs = listOf("preview", "next").mapIndexed { index, id ->
            SwipeTab(id, id, index, 2, listOf(SwipePane(id, id, ProgramIdentity.Terminal)))
        }
        val opened = mutableListOf<String>()
        var mounted: TerminalView? = null
        try {
            ui.runOnIdle { client.preview() }
            ui.setContent {
                val motionScope = rememberCoroutineScope()
                motion = remember { PaneSwipe(motionScope) }
                MaterialTheme {
                    FocusedPane(client, AppState(phase = "preview"), "preview", 10f,
                        false, true, false, { _, _ -> false }, { false }, {}, { mounted = it },
                        onSwipe = {}, tabs = tabs, motion = motion, onOpenPane = { opened.add(it) },
                        swipeThumbnail = { _, _ -> mounted?.screen })
                }
            }
            ui.waitUntil(5000) { mounted?.screen != null }
            ui.runOnIdle {
                val width = mounted!!.width
                motion.drag("preview", tabs.first(), resolveSwipeNeighbor(tabs, "preview", 1)!!,
                    -width * .5f, width, 56f)
            }
            ui.onRoot().performTouchInput {
                down(Offset(width * .75f, center.y))
                moveTo(Offset(width * .25f, center.y))
                up()
            }
            ui.runOnIdle { assertEquals(listOf("next"), opened) }
        } finally {
            ui.runOnIdle { client.close(); scope.cancel() }
        }
    }

    @Test fun swipeStartedOnThePlaceholderSurvivesTheFirstLiveFrame() {
        val scope = CoroutineScope(Job() + Dispatchers.Main.immediate)
        val client = ui.runOnIdle { RexConnection(ApplicationProvider.getApplicationContext(), scope, "") }
        val tabs = listOf("preview", "next").mapIndexed { index, id ->
            SwipeTab(id, id, index, 2, listOf(SwipePane(id, id, ProgramIdentity.Terminal)))
        }
        val selected = mutableStateOf("preview")
        var mounted: TerminalView? = null
        try {
            ui.setContent {
                MaterialTheme {
                    FocusedPane(client, AppState(phase = "preview"), selected.value, 10f,
                        false, true, false, { _, _ -> false }, { false }, {}, { mounted = it },
                        onSwipe = {}, tabs = tabs, onOpenPane = { selected.value = it; true })
                }
            }
            ui.onRoot().performTouchInput {
                down(Offset(width * .8f, center.y))
                moveTo(center)
            }
            ui.runOnIdle {
                assertNull(mounted)
                client.preview()
            }
            ui.waitUntil(5000) { mounted?.screen != null }
            ui.onRoot().performTouchInput {
                moveTo(Offset(width * .2f, center.y))
                up()
            }
            ui.runOnIdle { assertEquals("next", selected.value) }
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
