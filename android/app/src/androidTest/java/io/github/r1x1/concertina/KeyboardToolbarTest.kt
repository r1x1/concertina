package io.github.r1x1.concertina

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class KeyboardToolbarTest {
    @get:Rule val ui=createComposeRule()
    @Test fun dragSortsRemovesAddsAndReplacesAtTheLimit() {
        var saved: List<ToolbarKey>?=null
        ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {KeyboardToolbarSheet(ToolbarLayout.defaults,{saved=it},{})}}
        capture()
        drag("Toolbar slot 1: Escape","Toolbar slot 3: Alt")
        ui.onNodeWithContentDescription("Toolbar slot 3: Escape").assertExists()
        drag("Toolbar slot 3: Escape","Available toolbar buttons")
        ui.onNodeWithContentDescription("Available button: Escape").assertExists()
        drag("Available button: Paste","Toolbar slot 1: Ctrl")
        ui.onNodeWithContentDescription("Toolbar slot 1: Paste").assertExists()
        drag("Available button: Backspace","Toolbar slot 7: Enter")
        ui.onNodeWithContentDescription("Toolbar slot 7: Backspace").assertExists()
        ui.onNodeWithContentDescription("Available button: Enter").assertExists()
        ui.onNodeWithText("Save").performClick()
        ui.runOnIdle {
            assertEquals(7,saved!!.size);assertEquals(ToolbarKey.PASTE,saved!!.first());assertEquals(ToolbarKey.BACKSPACE,saved!!.last())
            assertFalse(ToolbarKey.ESCAPE in saved!!);assertFalse(ToolbarKey.ENTER in saved!!)
        }
    }
    @Test fun paletteNamesTheEffectOfTheNextTap() {
        var saved: List<ToolbarKey>? = null
        ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults.first { it.dark }) {
            KeyboardToolbarSheet(ToolbarLayout.defaults, { saved = it }, {})
        } }
        ui.onNodeWithText("Replace Escape").assertIsDisplayed()
        ui.onNodeWithText("Reset defaults").assertIsNotEnabled()
        ui.onNodeWithContentDescription("Toolbar slot 3: Alt").performClick()
        ui.onNodeWithText("Replace Alt").assertIsDisplayed()
        ui.onNodeWithContentDescription("Available button: Paste").performClick()
        ui.onNodeWithContentDescription("Toolbar slot 3: Paste").assertIsSelected()
        ui.onNodeWithText("Replace Paste").assertIsDisplayed()
        ui.onNodeWithText("Remove selected").performClick()
        ui.onNodeWithText("Add a key").assertIsDisplayed()
        ui.onNodeWithContentDescription("Available button: Alt").performClick()
        ui.onNodeWithContentDescription("Toolbar slot 7: Alt").assertIsSelected()
        ui.onNodeWithText("Replace Alt").assertIsDisplayed()
        ui.onNodeWithText("Save").performClick()
        ui.runOnIdle { assertEquals(ToolbarLayout.defaults - ToolbarKey.ALT + ToolbarKey.ALT, saved) }
    }

    @Test fun tappingAndAccessibilityCanEditWithoutDraggingAndCancelKeepsTheOrder() {
        var saved: List<ToolbarKey>?=null
        ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {KeyboardToolbarSheet(ToolbarLayout.defaults,{saved=it},{})}}
        ui.onNodeWithText("Remove selected").performClick()
        ui.onNodeWithContentDescription("Available button: Paste").performClick()
        val actions=ui.onNodeWithContentDescription("Toolbar slot 7: Paste").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.CustomActions]
        ui.runOnIdle {actions.first {it.label=="Move left"}.action()}
        ui.onNodeWithContentDescription("Toolbar slot 6: Paste").assertExists()
        ui.onNodeWithContentDescription("Toolbar slot 1: Ctrl").performTouchInput {down(center);advanceEventTime(700);moveBy(androidx.compose.ui.geometry.Offset(40f,0f));cancel()}
        ui.onNodeWithContentDescription("Toolbar slot 1: Ctrl").assertExists()
        ui.onNodeWithText("Save").performClick()
        ui.runOnIdle {assertEquals(7,saved!!.size);assertEquals(ToolbarKey.PASTE,saved!![5])}
    }
    @Test fun previewKeepsFixedControlsVisibleAndNoninteractiveWhenKeysOverflow() {
        var direction by mutableStateOf(LayoutDirection.Ltr)
        ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale=2f),
                LocalLayoutDirection provides direction) {
                KeyboardToolbarSheet(ToolbarLayout.defaults,{}, {})
            }
        }}
        val remove=ui.onNodeWithText("Remove selected").getUnclippedBoundsInRoot()
        val rail=ui.onNodeWithContentDescription("Your toolbar drop area").getUnclippedBoundsInRoot()
        assertTrue(remove.bottom<=rail.top)
        for (description in listOf("Fn, fixed toolbar control","Keyboard, fixed toolbar control")) {
            val control=ui.onNodeWithContentDescription(description).assertIsDisplayed().assertHasNoClickAction()
            val bounds=control.getUnclippedBoundsInRoot()
            assertEquals(48f,(bounds.right-bounds.left).value,.6f)
            assertEquals(48f,(bounds.bottom-bounds.top).value,.6f)
        }
        ui.onNodeWithContentDescription("Toolbar slot 7: Enter").performScrollTo().assertIsDisplayed()
        ui.onNodeWithContentDescription("Fn, fixed toolbar control").assertIsDisplayed()
        ui.onNodeWithContentDescription("Keyboard, fixed toolbar control").assertIsDisplayed()

        ui.runOnIdle { direction = LayoutDirection.Rtl }
        ui.onNodeWithContentDescription("Toolbar slot 1: Escape").performScrollTo().assertIsDisplayed()
        val fn = ui.onNodeWithContentDescription("Fn, fixed toolbar control").assertIsDisplayed().getUnclippedBoundsInRoot()
        val keyboard = ui.onNodeWithContentDescription("Keyboard, fixed toolbar control").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(keyboard.right <= fn.left)
    }

    @Test fun paletteTilesUseTheSameMinimumHeightAtLargeText() {
        var fontScale by mutableFloatStateOf(1f)
        ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
            SettingsWindow {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    KeyboardToolbarSheet(ToolbarLayout.defaults, {}, {})
                }
            }
        } }
        fun height(label: String): Float {
            val description = "Available button: $label"
            ui.onNodeWithContentDescription("Available toolbar buttons")
                .performScrollToNode(hasContentDescription(description))
            val bounds = ui.onNodeWithContentDescription(description).assertIsDisplayed().getUnclippedBoundsInRoot()
            return (bounds.bottom - bounds.top).value
        }
        val normalHeight = height("Home")
        assertEquals(58f, normalHeight, 0.6f)
        assertEquals(normalHeight, height("Delete"), 0.6f)

        ui.runOnIdle { fontScale = 2f }
        val largeHeight = height("Home")
        assertTrue(largeHeight > normalHeight)
        assertEquals(largeHeight, height("Delete"), 0.6f)
        assertEquals(largeHeight, height("Paste"), 0.6f)
    }
    @Test fun paletteScrollingAndBoundaryFlingsNeverMoveOrDismissTheDrawer() {
        var closed=false
        ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {KeyboardToolbarSheet(ToolbarLayout.defaults,{}, {closed=true})}}
        val initial=ui.onNodeWithText("Keyboard toolbar").fetchSemanticsNode().boundsInRoot.top
        val palette=ui.onNodeWithContentDescription("Available toolbar buttons")
        repeat(3) {
            palette.performTouchInput {swipeDown(durationMillis=150)}
            ui.onNodeWithText("Keyboard toolbar").assertIsDisplayed()
            ui.runOnIdle {assertFalse(closed)}
            assertEquals("Palette overscroll must not move its drawer",initial,ui.onNodeWithText("Keyboard toolbar").fetchSemanticsNode().boundsInRoot.top,1f)
        }
        repeat(4) {palette.performTouchInput {swipeUp(durationMillis=150)}}
        ui.onNodeWithContentDescription("Available button: F12").assertIsDisplayed()
        repeat(5) {palette.performTouchInput {swipeDown(durationMillis=150)}}
        ui.onNodeWithContentDescription("Available button: Paste").assertIsDisplayed()
        ui.runOnIdle {assertFalse(closed)}
        assertEquals(initial,ui.onNodeWithText("Keyboard toolbar").fetchSemanticsNode().boundsInRoot.top,1f)
        ui.onNodeWithContentDescription("Close keyboard toolbar").performClick()
        ui.runOnIdle {assertTrue(closed)}
    }
    @Test fun fullScreenEditorDismissesFromSystemBackOrNavigationButton() {
        var dismissals=0
        var open by mutableStateOf(true)
        ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {
            if(open) KeyboardToolbarSheet(ToolbarLayout.defaults,{}, {dismissals++;open=false})
        }}
        ui.onNodeWithText("PREVIEW").performClick()
        ui.runOnIdle {assertEquals(0,dismissals)}
        androidx.test.espresso.Espresso.pressBack()
        ui.runOnIdle {assertEquals(1,dismissals);open=true}
        ui.onNodeWithContentDescription("Close keyboard toolbar").performClick()
        ui.runOnIdle {assertEquals(2,dismissals)}
    }
    private fun drag(source: String,target: String) {
        val from=ui.onNodeWithContentDescription(source).fetchSemanticsNode().boundsInRoot
        val to=ui.onNodeWithContentDescription(target).fetchSemanticsNode().boundsInRoot
        ui.onNodeWithContentDescription(source).performTouchInput {
            down(center);advanceEventTime(700)
            moveTo(to.center-from.topLeft,delayMillis=300)
            up()
        }
        ui.waitForIdle()
    }
    private fun capture() {
        ui.waitForIdle();Thread.sleep(300)
        val instrumentation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        java.io.File(instrumentation.targetContext.cacheDir,"keyboard-toolbar-editor.png").outputStream().use {
            instrumentation.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
        }
    }
}
