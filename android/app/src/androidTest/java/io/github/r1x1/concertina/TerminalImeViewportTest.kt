package io.github.r1x1.concertina

import android.animation.ValueAnimator
import android.app.Application
import android.view.WindowManager
import android.content.res.Configuration
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class TerminalImeViewportTest {
    @get:Rule val ui=createComposeRule()
    @Test fun paneControlHandoffDoesNotChangeTheKeyboardHeight() {
        lateinit var outgoing: TerminalView;lateinit var incoming: TerminalView
        ui.setContent {Row(Modifier.fillMaxSize()) {
            AndroidView(factory={TerminalView(it).also {v->outgoing=v;v.controlled=true}},modifier=Modifier.weight(1f).fillMaxHeight())
            AndroidView(factory={TerminalView(it).also {v->incoming=v}},modifier=Modifier.weight(1f).fillMaxHeight())
        }}
        ui.runOnIdle {outgoing.keyboard()}
        ui.waitUntil(7000) {ViewCompat.getRootWindowInsets(outgoing)?.isVisible(WindowInsetsCompat.Type.ime())==true}
        android.os.SystemClock.sleep(1200)
        val heights=mutableListOf<Int>();var sampling=true
        val sampler=object: android.view.Choreographer.FrameCallback {
            override fun doFrame(time: Long) {
                heights+=ViewCompat.getRootWindowInsets(outgoing)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
                if(sampling) android.view.Choreographer.getInstance().postFrameCallback(this)
            }
        }
        try {
            ui.runOnIdle {android.view.Choreographer.getInstance().postFrameCallback(sampler);outgoing.controlled=false}
            // Include the real navigation gap before the next pane is acknowledged.
            android.os.SystemClock.sleep(250)
            ui.runOnIdle {incoming.controlled=true;incoming.requestFocus()}
            android.os.SystemClock.sleep(700)
            ui.runOnIdle {
                sampling=false;android.view.Choreographer.getInstance().removeFrameCallback(sampler)
                assertTrue("Sample the keyboard throughout the handoff",heights.size>10)
                assertTrue("Gboard must keep its layout while transferring pane focus: $heights",heights.min()>0 && heights.max()-heights.min()<=2)
                assertTrue(incoming.hasFocus())
            }
        } finally {ui.runOnIdle {sampling=false;android.view.Choreographer.getInstance().removeFrameCallback(sampler);incoming.hideKeyboard()}}
    }

    @Test fun focusedTerminalResizesWithTheKeyboardAndRestoresItsGrid() {
        val scope = CoroutineScope(Job() + Dispatchers.Main.immediate)
        val application = ApplicationProvider.getApplicationContext<Application>()
        val client = ui.runOnIdle { RexConnection(application, scope, "") }
        var mounted: TerminalView? = null
        var viewportHeight = 0
        val appSurface = Color.Magenta
        val toolbarSurfaces = mutableListOf<Color>()
        try {
            ui.runOnIdle {
                val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).first()
                WindowCompat.setDecorFitsSystemWindows(activity.window, false)
                activity.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                client.preview()
            }
            ui.setContent {
                MaterialTheme(colorScheme = lightColorScheme(surface = appSurface)) {
                    Column(Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
                        Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { viewportHeight = it.height }) {
                            FocusedPane(client, AppState(phase = "preview"), "preview", 10f, true, true, false,
                                { _, _ -> false }, { false }, {}, { mounted = it }, {})
                        }
                        KeyboardToolbarTheme(true) {
                            val surface = MaterialTheme.colorScheme.surface
                            SideEffect { if (toolbarSurfaces.lastOrNull() != surface) toolbarSurfaces += surface }
                            Spacer(Modifier.height(48.dp))
                        }
                    }
                }
            }
            ui.waitUntil(5000) { mounted?.height?.let { it > 0 } == true }
            val view = ui.runOnIdle { mounted!! }
            val fullHeight = ui.runOnIdle { view.height }
            val fullGrid = ui.runOnIdle { view.dimensions }
            ui.runOnIdle { view.keyboard() }
            ui.waitUntil(7000) {
                ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == true &&
                    viewportHeight in 1 until fullHeight
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val context = view.context
                val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
                val systemSurface = (if (night) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)).surface
                ui.waitUntil(7000) { ui.runOnUiThread { toolbarSurfaces.lastOrNull() == systemSurface } }
                ui.runOnIdle {
                    assertEquals(appSurface, toolbarSurfaces.first())
                    assertTrue("Toolbar animates with the keyboard", toolbarSurfaces.any { it != appSurface && it != systemSurface })
                }
            }
            ui.runOnIdle {
                assertEquals(viewportHeight, view.height)
                assertEquals(fullGrid.first, view.dimensions.first)
                assertTrue(view.dimensions.second in 1 until fullGrid.second)
                view.hideKeyboard()
            }
            ui.waitUntil(7000) { viewportHeight == fullHeight }
            ui.runOnIdle {
                assertEquals(viewportHeight, view.height)
                assertEquals(fullGrid, view.dimensions)
            }
        } finally {
            ui.runOnIdle { mounted?.hideKeyboard(); client.close(); scope.cancel() }
        }
    }

    @Test fun keyboardMotionKeepsThePreviousGridUntilTheSamePaneAcknowledgesTheResize() {
        assumeTrue(ValueAnimator.areAnimatorsEnabled())
        var mounted by mutableStateOf<TerminalView?>(null)
        val requests = mutableListOf<Pair<Int, Int>>()
        val palette = TerminalPalette.Dark
        fun frame(grid: Pair<Int, Int>) = TerminalScreen(
            grid.first, grid.second, 1, grid.second - 1, palette.foreground, palette.background,
            listOf(TerminalCell(0, grid.second - 1, "$", palette.foreground, palette.background, 0, 1)),
        )
        ui.runOnIdle {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).first()
            WindowCompat.setDecorFitsSystemWindows(activity.window, false)
            activity.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        ui.setContent {
            TrackTerminalImeResize(mounted, enabled = true)
            Box(Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
                AndroidView(
                    factory = { context -> TerminalView(context).also { view ->
                        view.controlled = true
                        view.onImeDimensions = { columns, rows -> requests += columns to rows }
                        mounted = view
                    } },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        ui.waitUntil(5000) { mounted?.dimensions?.first?.let { it > 2 } == true }
        val view = ui.runOnIdle { mounted!! }
        val fullGrid = ui.runOnIdle { view.dimensions }
        try {
            ui.runOnIdle {
                view.screen = frame(fullGrid)
                view.keyboard()
            }
            ui.waitUntil(7000) { ui.runOnUiThread { requests.isNotEmpty() } }
            val keyboardGrid = ui.runOnIdle {
                val grid = requests.single()
                assertEquals(fullGrid.first, grid.first)
                assertTrue(grid.second < fullGrid.second)
                assertEquals(fullGrid.second, view.screen?.rows)
                assertTrue("The previous grid remains visible while Rex is still on the old size", view.showingImeSnapshot)
                view.presentFrame(frame(fullGrid).copy(cursorBlinking = true))
                assertTrue("A normal old-grid content update cannot cancel the IME handoff", view.showingImeSnapshot)
                view.presentFrame(frame(grid))
                assertTrue("The acknowledging grid starts the reveal", view.showingImeSnapshot)
                grid
            }
            ui.waitUntil(2000) { ui.runOnUiThread { !view.showingImeSnapshot } }

            ui.runOnIdle { view.hideKeyboard() }
            ui.waitUntil(7000) { ui.runOnUiThread { requests.size == 2 } }
            ui.runOnIdle {
                assertEquals(fullGrid, requests.last())
                assertEquals(keyboardGrid.second, view.screen?.rows)
                assertTrue("The previous grid remains visible while the keyboard closes", view.showingImeSnapshot)
                view.presentFrame(frame(fullGrid))
            }
            ui.waitUntil(2000) { ui.runOnUiThread { !view.showingImeSnapshot } }
            ui.runOnIdle { assertEquals(listOf(keyboardGrid, fullGrid), requests) }

            // Reverse before the smaller grid arrives. The current frame still matches the
            // full viewport, but the remote must receive the request that undoes the first resize.
            ui.runOnIdle { view.keyboard() }
            ui.waitUntil(7000) { ui.runOnUiThread { requests.size == 3 } }
            ui.runOnIdle {
                assertTrue(requests.last().second < fullGrid.second)
                assertEquals(fullGrid.second, view.screen?.rows)
                view.hideKeyboard()
            }
            ui.waitUntil(7000) { ui.runOnUiThread { requests.size == 4 } }
            ui.runOnIdle { assertEquals(fullGrid, requests.last()) }
        } finally {
            ui.runOnIdle { view.hideKeyboard() }
        }
    }
}
