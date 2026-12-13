package io.github.r1x1.concertina

import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ExtraKeysButtonTest {
    @get:Rule val ui = createComposeRule()
    private val sent = mutableListOf<String>()
    private var controlled by mutableStateOf(true)
    private var target by mutableStateOf("first")
    private var downTime = 0L

    private lateinit var terminal: TerminalView

    private fun fixture(
        withEditor: Boolean = false,
        macros: List<FnMacro> = FnMacroConfig.defaults,
        menu: List<FnMenuSection> = FnMenuLayout.defaults,
    ) {
        if (withEditor) ui.runOnIdle {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).first()
            WindowCompat.setDecorFitsSystemWindows(activity.window, false)
            activity.window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        ui.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), contentAlignment = Alignment.BottomEnd) {
                    if (withEditor) AndroidView(
                        factory = { TerminalView(it).also { view -> terminal = view; view.controlled = true } },
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(Modifier.height(48.dp)) {
                        ExtraKeysButton(controlled, target, menu,
                            ToolbarLayout.catalog(ControlShortcutConfig.defaults, macros),
                            ToolbarEnterAction.SEND, canCopy = true, isActive = { false },
                            onActivate = { item ->
                                sent += when (item) {
                                    ToolbarKey.ENTER -> "send"
                                    is ToolbarButton.Macro -> item.macro.sequence
                                    else -> item.id
                                }
                            })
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

    @Test fun choosingAKeySendsImmediatelyAndCanReopenDuringDismissal() {
        fixture(menu = listOf(FnMenuSection("input", "Input", listOf(ToolbarKey.ENTER.id))))
        val send = ui.onNodeWithContentDescription("Send prompt")
        fn.performClick()
        send.assertIsDisplayed()
        ui.mainClock.autoAdvance = false
        send.performClick()
        ui.mainClock.advanceTimeBy(DismissMillis / 2L)
        ui.runOnIdle { assertEquals(listOf("send"), sent) }
        send.assertDoesNotExist()
        fn.performClick()
        ui.mainClock.autoAdvance = true
        send.assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals(listOf("send", "send"), sent) }
        send.assertDoesNotExist()
    }

    @Test fun flyoutSitsOneBubbleGapAboveFn() {
        fixture()
        fn.performClick()
        val bubble = ui.onNodeWithContentDescription("Fn menu").screenBounds()
        with(ui.density) { assertEquals(8.dp.toPx(), (fn.screenBounds().top - bubble.bottom).toFloat(), 2.dp.toPx()) }
    }

    @Test fun flyoutStaysAnchoredWithTheKeyboardOpen() {
        fixture(withEditor = true)
        ui.runOnIdle { terminal.keyboard() }
        fun keyboardVisible() = ui.runOnUiThread {
            ViewCompat.getRootWindowInsets(terminal)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
        ui.waitUntil(7000) {
            keyboardVisible() && ui.runOnUiThread {
                val ime = ViewCompat.getRootWindowInsets(terminal)!!.getInsets(WindowInsetsCompat.Type.ime()).bottom
                val location = IntArray(2)
                terminal.getLocationInWindow(location)
                ime > 0 && kotlin.math.abs(terminal.rootView.height - ime - location[1] - terminal.height) <= 1
            }
        }
        fn.performClick()
        val menu = ui.onNodeWithContentDescription("Fn menu")
        val bubble = menu.screenBounds()
        with(ui.density) { assertEquals(8.dp.toPx(), (fn.screenBounds().top - bubble.bottom).toFloat(), 2.dp.toPx()) }
        assertTrue(keyboardVisible())
        touch(MotionEvent.ACTION_DOWN, fn)
        touch(MotionEvent.ACTION_UP, fn)
        menu.assertDoesNotExist()
        assertTrue(keyboardVisible())
        ui.runOnIdle { terminal.hideKeyboard() }
    }

    @Test fun emptyMenuPointsToKeyboardSettingsWithoutSendingInput() {
        fixture(menu = emptyList())
        fn.performClick()
        f12.assertDoesNotExist()
        ui.onNodeWithText("Settings → Keyboard → Fn menu", substring = true).assertIsDisplayed()
        ui.onNodeWithContentDescription("Edit Fn menu").assertDoesNotExist()
        ui.runOnIdle { assertTrue(sent.isEmpty()) }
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

    @Test fun releaseOnTheSelectedEnterActionSendsIt() {
        fixture(menu = listOf(FnMenuSection("test", "Test", listOf("f12", "enter"))))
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

    @Test fun onlySelectedMacrosAppearAndRunByTapOrHoldWithControl() {
        val claude = FnMacroConfig.defaults.first()
        fixture(menu = listOf(FnMenuSection("test", "Test", listOf("macro:claude", "f12"))))
        val macro = ui.onNodeWithText(claude.label)
        fn.performClick()
        ui.onNodeWithText("Codex").assertDoesNotExist()
        macro.assertIsEnabled().performClick()
        macro.assertDoesNotExist()

        hold()
        touch(MotionEvent.ACTION_MOVE, macro)
        macro.assertIsSelected()
        ui.runOnIdle { assertEquals(listOf(claude.sequence), sent) }
        touch(MotionEvent.ACTION_UP, macro)
        macro.assertDoesNotExist()

        ui.runOnIdle { controlled = false }
        fn.performClick()
        macro.assertIsNotEnabled()
        ui.runOnIdle { assertEquals(List(2) { claude.sequence }, sent) }
    }

    @Test fun longMenusScrollThroughNamedSectionsAndRunTheLastButton() {
        val macros = List(300) { FnMacro("m$it", "Command $it", "run $it") }
        fixture(macros = macros, menu = listOf(
            FnMenuSection("first", "Commands", macros.dropLast(1).map { "macro:${it.id}" }),
            FnMenuSection("last", "Favorites", listOf("macro:m299")),
        ))
        fn.performClick()
        ui.onNodeWithText("Command 0").assertIsDisplayed()
        ui.onNodeWithText("Command 299").assertDoesNotExist()
        ui.onNodeWithText("Jump to section").assertDoesNotExist()
        ui.onNodeWithContentDescription("Edit Fn menu").assertDoesNotExist()
        ui.onNodeWithContentDescription("More Fn buttons").performClick()
        ui.onNode(hasScrollToIndexAction()).performScrollToIndex(301)
        ui.onNodeWithText("Favorites").assertIsDisplayed()
        ui.onNodeWithText("Command 299").assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals(listOf("run 299"), sent) }
    }
}
