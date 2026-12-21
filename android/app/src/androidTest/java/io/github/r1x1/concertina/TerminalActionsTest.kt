package io.github.r1x1.concertina

import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.ViewCompat
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso.pressBack
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TerminalActionsTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun actionRowsStayAlignedAtLargeTextAndKeepTheirControlRequirements() {
        val actions = mutableListOf<String>()
        ui.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                ConcertinaTheme(false, ThemeCatalog.defaults[1]) {
                    PaneMenu(actions)
                }
            }
        }

        val trigger = ui.onNodeWithContentDescription("Terminal actions")
        trigger.performClick()
        val popup = ui.onNode(isPopup()).screenBounds()
        val anchor = trigger.screenBounds()
        assertTrue(popup.top > anchor.bottom)
        assertTrue(anchor.centerX() in popup.left..popup.right)
        val copy = ui.onNode(hasText("Copy viewport") and hasAnyAncestor(isPopup())).assertIsEnabled()
        val paste = ui.onNodeWithText("Paste").assertIsNotEnabled()
        val file = ui.onNodeWithText("Attach file").assertIsNotEnabled()
        val image = ui.onNodeWithText("Attach image").assertIsNotEnabled()
        val resume = ui.onNodeWithText("Codex · Working directory is outside the resume rule")
            .assertIsDisplayed().assertHasNoClickAction()
        assertTrue(resume.getUnclippedBoundsInRoot().bottom <= copy.getUnclippedBoundsInRoot().top)
        val bounds = listOf(copy, paste, file, image).map { it.getUnclippedBoundsInRoot() }
        for ((above, below) in bounds.zipWithNext()) {
            assertTrue(above.bottom <= below.top)
            assertEquals(above.left.value, below.left.value, 0.6f)
            assertEquals(above.right.value, below.right.value, 0.6f)
        }
        assertTrue(bounds.all { (it.bottom - it.top).value >= 47.5f })
        ui.onNodeWithText("Take control").assertIsEnabled()
        copy.performClick()
        ui.onNode(isPopup()).assertDoesNotExist()
        ui.runOnIdle { assertEquals(listOf("copy viewport", "dismiss"), actions) }
    }

    @Test fun closeTargetsTheTabForASingleTerminal() {
        val actions = mutableListOf<String>()
        ui.setContent { PaneMenu(actions) }
        ui.onNodeWithContentDescription("Terminal actions").performClick()
        ui.onNodeWithText("Close pane").assertDoesNotExist()
        ui.onNodeWithText("Close tab").performScrollTo().performClick()
        ui.runOnIdle { assertEquals(listOf("dismiss", "close tab"), actions) }
    }

    @Test fun filesAreAvailableWithoutTakingControl() {
        val actions = mutableListOf<String>()
        ui.setContent { PaneMenu(actions) }
        ui.onNodeWithContentDescription("Terminal actions").performClick()
        ui.onNodeWithText("New tab…").assertDoesNotExist()
        ui.onNodeWithText("View output").assertDoesNotExist()
        ui.onNodeWithText("Files").performScrollTo().performClick()
        ui.onNode(isPopup()).assertDoesNotExist()
        ui.runOnIdle { assertEquals(listOf("dismiss", "files"), actions) }
    }

    @Test fun portForwardingIsAvailableWithoutTakingControl() {
        val actions = mutableListOf<String>()
        ui.setContent { PaneMenu(actions) }
        ui.onNodeWithContentDescription("Terminal actions").performClick()
        ui.onNodeWithText("Port forwarding").performScrollTo().performClick()
        ui.onNode(isPopup()).assertDoesNotExist()
        ui.runOnIdle { assertEquals(listOf("dismiss", "port forwarding"), actions) }
    }

    @Test fun tappingTheTriggerAgainTappingOutsideAndBackDismissThePopup() {
        val actions = mutableListOf<String>()
        ui.setContent {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                PaneMenu(actions)
                Box(Modifier.size(40.dp).testTag("outside"))
            }
        }

        val trigger = ui.onNodeWithContentDescription("Terminal actions")
        val popup = ui.onNode(isPopup())
        // performTouchInput dispatches directly to the view. Only Android's
        // window manager delivers ACTION_OUTSIDE to the separate popup window.
        fun SemanticsNodeInteraction.tapScreen() {
            val bounds = screenBounds()
            val down = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                    bounds.exactCenterX(), bounds.exactCenterY(), 0)
                try {
                    InstrumentationRegistry.getInstrumentation().sendPointerSync(event)
                } finally {
                    event.recycle()
                }
            }
        }
        for (dismiss in listOf<() -> Unit>(
            { trigger.tapScreen() },
            { ui.onNodeWithTag("outside").tapScreen() },
            ::pressBack,
        )) {
            trigger.tapScreen()
            popup.assertIsDisplayed()
            dismiss()
            popup.assertDoesNotExist()
        }
        ui.runOnIdle { assertEquals(listOf("dismiss", "dismiss"), actions) }
    }

    @Test fun openingAndChoosingACopyActionLeavesTheKeyboardVisible() {
        ui.setContent {
            Column {
                PaneMenu()
                BasicTextField("", {}, Modifier.testTag("input"))
            }
        }
        val input = ui.onNodeWithTag("input")
        input.performTouchInput { click() }
        fun keyboardVisible(): Boolean = ui.runOnUiThread {
            ViewCompat.getRootWindowInsets(ui.activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
        ui.waitUntil(8_000) { keyboardVisible() }
        ui.onNodeWithContentDescription("Terminal actions").performTouchInput { click() }
        ui.onNode(isPopup()).assertIsDisplayed()
        assertTrue(keyboardVisible())
        ui.onNodeWithText("Copy viewport").performClick()
        input.assertIsFocused()
        assertTrue(keyboardVisible())
    }

    @Composable private fun PaneMenu(actions: MutableList<String> = mutableListOf()) {
        var open by remember { mutableStateOf(false) }
        PaneStatusBar(
            title = "Shell",
            program = ProgramIdentity.Terminal,
            status = null,
            phase = "connected",
            networkAvailable = true,
            ready = true,
            controlled = false,
            onBrowser = {},
            onNewTab = {},
            onMenu = { open = !open },
            menu = { trigger ->
                if (open) TerminalActions(
                    title = "Shell",
                    server = "Test server",
                    controlled = false,
                    ready = true,
                    dimensions = 80 to 24,
                    onControl = { actions.add("take control") },
                    onPaste = { actions.add("paste") },
                    onImage = { actions.add("attach image") },
                    onFile = { actions.add("attach file") },
                    onCopy = { actions.add("copy viewport") },
                    onForwards = { actions.add("port forwarding") },
                    onFiles = { actions.add("files") },
                    onDismiss = { open = false; actions.add("dismiss") },
                    close = TerminalCloseTarget("s", "tab", "Shell", true, listOf("shell")),
                    onClose = { actions.add("close ${it.id}") },
                    programResume = ProgramResumeStatus("blocked", "Codex", "dir_not_allowed"),
                    triggerBounds = trigger,
                )
            },
        )
    }
}
