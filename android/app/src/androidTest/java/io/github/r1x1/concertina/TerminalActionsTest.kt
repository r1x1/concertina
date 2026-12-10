package io.github.r1x1.concertina

import androidx.compose.runtime.CompositionLocalProvider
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

    @Test fun actionTilesStayLabeledAndKeepTheirControlRequirements() {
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
                        programResume = null,
                    )
                }
            }
        }

        val copy = ui.onNodeWithText("Copy viewport").assertIsEnabled()
        val paste = ui.onNodeWithText("Paste").assertIsNotEnabled()
        val file = ui.onNodeWithText("Attach file").assertIsNotEnabled()
        val image = ui.onNodeWithText("Attach image").assertIsNotEnabled()
        val copyBounds = copy.getUnclippedBoundsInRoot()
        val pasteBounds = paste.getUnclippedBoundsInRoot()
        val fileBounds = file.getUnclippedBoundsInRoot()
        val imageBounds = image.getUnclippedBoundsInRoot()
        assertEquals(copyBounds.top.value, pasteBounds.top.value, 0.6f)
        assertEquals(fileBounds.top.value, imageBounds.top.value, 0.6f)
        assertTrue(fileBounds.top > copyBounds.bottom)
        assertTrue(copyBounds.right < pasteBounds.left)
        assertTrue(fileBounds.right < imageBounds.left)
        assertTrue(listOf(copyBounds, pasteBounds, fileBounds, imageBounds).all {
            (it.bottom - it.top).value >= 51.5f
        })
        ui.onNodeWithText("Take control").assertIsEnabled()
        copy.performClick()
        ui.runOnIdle { assertEquals(listOf("copy viewport", "dismiss"), actions) }
    }
}
