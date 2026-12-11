package io.github.r1x1.concertina

import android.view.inspector.WindowInspector
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.filters.SdkSuppress
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TerminalActionsTest {
    @get:Rule val ui = createComposeRule()

    @Test fun actionRowsStayAlignedAtLargeTextAndKeepTheirControlRequirements() {
        val actions = mutableListOf<String>()
        ui.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                ConcertinaTheme(false, ThemeCatalog.defaults[1]) {
                    TerminalActions(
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
                        onDismiss = { actions.add("dismiss") },
                        onClosePane = { actions.add("close pane") },
                        programResume = ProgramResumeStatus("blocked", "Codex", "dir_not_allowed"),
                    )
                }
            }
        }

        val copy = ui.onNodeWithText("Copy viewport").assertIsEnabled()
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
        assertTrue(bounds.all { (it.bottom - it.top).value >= 51.5f })
        ui.onNodeWithText("Take control").assertIsEnabled()
        copy.performClick()
        ui.runOnIdle { assertEquals(listOf("copy viewport", "dismiss"), actions) }
    }

    @SdkSuppress(minSdkVersion = 29)
    @Test fun sheetHonorsChangesToImmersiveMode() {
        val immersive = mutableStateOf(true)
        ui.setContent {
            CompositionLocalProvider(LocalImmersiveStatusBar provides immersive.value) {
                TerminalActions("Shell", "Server", false, true, null,
                    onControl = {}, onPaste = { false }, onImage = {}, onFile = {}, onCopy = {},
                    onDismiss = {}, onClosePane = null, programResume = null)
            }
        }
        ui.onNodeWithText("Copy viewport").assertIsDisplayed()
        fun waitForSheetStatusBar(visible: Boolean) {
            ui.waitUntil(8000) {
                ui.runOnUiThread {
                    val windows = WindowInspector.getGlobalWindowViews()
                    val focused = windows.singleOrNull { it.hasWindowFocus() }
                    val insets = focused?.let { ViewCompat.getRootWindowInsets(it) }
                    windows.size >= 2 && insets?.isVisible(WindowInsetsCompat.Type.statusBars()) == visible
                }
            }
        }
        waitForSheetStatusBar(false)
        ui.runOnIdle { immersive.value = false }
        waitForSheetStatusBar(true)
    }

}
