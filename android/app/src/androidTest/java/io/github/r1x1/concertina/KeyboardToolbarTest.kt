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
    private val buttons = ToolbarLayout.catalog(ControlShortcutConfig.defaults, FnMacroConfig.defaults)

    @Composable private fun SingleRowEditor(onSave: (List<ToolbarKey>) -> Unit, onClose: () -> Unit) {
        KeyboardToolbarSheet(ToolbarLayout.defaultRows, buttons, { rows ->
            onSave(rows.single().buttons.map { buttons.getValue(it) as ToolbarKey })
        }, onClose)
    }

    @Test fun dragSortsRemovesAddsAndReplacesAtTheLimit() {
        var saved: List<ToolbarKey>?=null
        ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {SingleRowEditor({saved=it},{})}}
        capture()
        drag("Toolbar slot 1: Escape","Toolbar slot 3: Alt")
        ui.onNodeWithContentDescription("Toolbar slot 3: Escape").assertExists()
        drag("Toolbar slot 3: Escape","Available toolbar buttons")
        ui.onNodeWithContentDescription("Available button: Escape").assertExists()
        ui.onNodeWithText("Functions").performClick()
        drag("Available button: Paste","Toolbar slot 1: Ctrl")
        ui.onNodeWithContentDescription("Toolbar slot 1: Paste").assertExists()
        ui.onNodeWithText("Keys").performClick()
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
            SingleRowEditor( { saved = it }, {})
        } }
        ui.onNodeWithText("Replace Escape").assertIsDisplayed()
        ui.onNodeWithText("Reset defaults").assertIsNotEnabled()
        ui.onNodeWithContentDescription("Toolbar slot 3: Alt").performClick()
        ui.onNodeWithText("Replace Alt").assertIsDisplayed()
        ui.onNodeWithText("Functions").performClick()
        ui.onNodeWithContentDescription("Available button: Paste").performClick()
        ui.onNodeWithContentDescription("Toolbar slot 3: Paste").assertIsSelected()
        ui.onNodeWithText("Replace Paste").assertIsDisplayed()
        ui.onNodeWithText("Remove button").performClick()
        ui.onNodeWithText("Add a button").assertIsDisplayed()
        ui.onNodeWithText("Keys").performClick()
        ui.onNodeWithContentDescription("Available button: Alt").performClick()
        ui.onNodeWithContentDescription("Toolbar slot 7: Alt").assertIsSelected()
        ui.onNodeWithText("Replace Alt").assertIsDisplayed()
        ui.onNodeWithText("Save").performClick()
        ui.runOnIdle { assertEquals(ToolbarLayout.defaults - ToolbarKey.ALT + ToolbarKey.ALT, saved) }
    }

    @Test fun newRowStartsAboveTheOriginalAndItsGripReordersMixedButtons() {
        val shortcut = ToolbarButton.Shortcut(ControlShortcut("Switch pane", "w + w"))
        val macro = ToolbarButton.Macro(FnMacro("status", "Status", "git status<Enter>"))
        var saved: List<ToolbarRow> = emptyList()
        ui.setContent {
            ConcertinaTheme(false, ThemeCatalog.defaults[1]) {
                KeyboardToolbarSheet(ToolbarLayout.defaultRows, buttons + listOf(shortcut, macro).associateBy { it.id },
                    onSave = { saved = it }, onClose = {})
            }
        }

        ui.onNodeWithText("Add row").performClick()
        ui.onNodeWithContentDescription("Row 2, Toolbar slot 1: Escape").assertIsDisplayed()
        ui.onNodeWithContentDescription("Available button: Arrows").assertIsDisplayed()
        ui.onNodeWithText("Remove row 1").assertIsDisplayed()
        ui.onNodeWithText("Remove button").assertIsNotEnabled()
        ui.onNodeWithText("Functions").performClick()
        ui.onNodeWithContentDescription("Available button: Paste").performClick()
        ui.onNodeWithText("Ctrl shortcuts").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Available toolbar buttons")
            .performScrollToNode(hasContentDescription("Available button: Switch pane"))
        ui.onNodeWithContentDescription("Available button: Switch pane").performClick()
        ui.onNodeWithText("Macros").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Available button: Status").performClick()
        ui.onNodeWithContentDescription("Row 1, Toolbar slot 3: Status").assertIsSelected()

        val paste = ui.onNodeWithContentDescription("Row 1, Toolbar slot 1: Paste").getUnclippedBoundsInRoot()
        val combo = ui.onNodeWithContentDescription("Row 1, Toolbar slot 2: Switch pane").getUnclippedBoundsInRoot()
        val escape = ui.onNodeWithContentDescription("Row 2, Toolbar slot 1: Escape").getUnclippedBoundsInRoot()
        assertEquals((combo.left - paste.right).value, (escape.top - paste.bottom).value, .6f)

        drag("Reorder toolbar row 1", "Reorder toolbar row 2", hold = false)
        ui.onNodeWithContentDescription("Row 1, Toolbar slot 1: Escape").assertIsDisplayed()
        ui.onNodeWithContentDescription("Row 2, Toolbar slot 3: Status").assertIsSelected()
        ui.onNodeWithText("Remove row 2").assertIsDisplayed()
        ui.onNodeWithText("Save").performClick()
        ui.runOnIdle {
            assertEquals(ToolbarLayout.defaultRows.single(), saved.first())
            assertEquals(listOf(ToolbarKey.PASTE.id, shortcut.id, macro.id), saved.last().buttons)
        }
    }

    @Test fun functionsCategoryOffersPasteAttachAndCopyWithAlignedTileHeights() {
        var saved: List<ToolbarRow> = emptyList()
        ui.setContent {
            ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                KeyboardToolbarSheet(ToolbarLayout.defaultRows, buttons, { saved = it }, {})
            }
        }
        ui.onNodeWithText("Add row").performClick()
        val arrowsHeight = ui.onNodeWithContentDescription("Available button: Arrows").getUnclippedBoundsInRoot()
            .let { (it.bottom - it.top).value }
        val ctrlHeight = ui.onNodeWithContentDescription("Available button: Ctrl").getUnclippedBoundsInRoot()
            .let { (it.bottom - it.top).value }
        assertEquals(ctrlHeight, arrowsHeight, 0.6f)

        ui.onNodeWithText("Functions").performClick()
        val functionLabels = listOf("Paste", "Attach file", "Attach image", "Copy viewport")
        val heights = functionLabels.map { label ->
            ui.onNodeWithContentDescription("Available button: $label").assertIsDisplayed()
                .getUnclippedBoundsInRoot().let { (it.bottom - it.top).value }
        }
        for (height in heights) assertEquals(heights.first(), height, 0.6f)
        for (label in functionLabels) {
            ui.onNodeWithContentDescription("Available button: $label").performClick()
        }
        ui.onNodeWithText("No more functions to add").assertIsDisplayed()
        ui.onNodeWithText("Save").performClick()
        ui.runOnIdle {
            assertEquals(
                listOf(ToolbarKey.PASTE.id, ToolbarKey.ATTACH_FILE.id, ToolbarKey.ATTACH_IMAGE.id, ToolbarKey.COPY_VIEWPORT.id),
                saved.first().buttons,
            )
        }
    }

    @Test fun buttonsCanMoveBetweenRowsAndRowsCanBeRemoved() {
        var saved: List<ToolbarRow> = emptyList()
        ui.setContent {
            ConcertinaTheme(false, ThemeCatalog.defaults[1]) {
                KeyboardToolbarSheet(ToolbarLayout.defaultRows, buttons, { saved = it }, {})
            }
        }
        ui.onNodeWithText("Add row").performClick()
        ui.onNodeWithText("Remove row 1").assertIsDisplayed()
        ui.onNodeWithContentDescription("Reorder toolbar row 2").performTouchInput { click() }
        ui.onNodeWithText("Remove row 2").assertIsDisplayed()
        drag("Row 2, Toolbar slot 1: Escape", "Toolbar row 1 drop area")
        ui.onNodeWithContentDescription("Row 1, Toolbar slot 1: Escape").assertIsSelected()
        ui.onNodeWithContentDescription("Row 2, Toolbar slot 1: Escape").assertDoesNotExist()
        ui.onNodeWithContentDescription("Remove row 1").performClick()
        ui.onNodeWithText("Save").performClick()
        ui.runOnIdle { assertEquals(ToolbarLayout.defaultRows.single().buttons.drop(1), saved.single().buttons) }
    }

    @Test fun tappingAndAccessibilityCanEditWithoutDraggingAndCancelKeepsTheOrder() {
        var saved: List<ToolbarKey>?=null
        ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {SingleRowEditor({saved=it},{})}}
        ui.onNodeWithText("Remove button").performClick()
        ui.onNodeWithText("Functions").performClick()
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
                SingleRowEditor({}, {})
            }
        }}
        val addRow=ui.onNodeWithText("Add row").getUnclippedBoundsInRoot()
        val removeButton=ui.onNodeWithText("Remove button").getUnclippedBoundsInRoot()
        val rail=ui.onNodeWithContentDescription("Your toolbar drop area").getUnclippedBoundsInRoot()
        assertTrue(addRow.bottom<=rail.top)
        assertTrue(rail.bottom<=removeButton.top)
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
                    SingleRowEditor( {}, {})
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
        assertEquals(normalHeight, height("Backspace"), 0.6f)

        ui.runOnIdle { fontScale = 2f }
        val largeHeight = height("Home")
        assertTrue(largeHeight > normalHeight)
        assertEquals(largeHeight, height("Delete"), 0.6f)
        assertEquals(largeHeight, height("Backspace"), 0.6f)
    }
    @Test fun paletteScrollingAndBoundaryFlingsNeverMoveOrDismissTheDrawer() {
        var closed=false
        ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {SingleRowEditor({}, {closed=true})}}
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
        ui.onNodeWithContentDescription("Available button: Backspace").assertIsDisplayed()
        ui.runOnIdle {assertFalse(closed)}
        assertEquals(initial,ui.onNodeWithText("Keyboard toolbar").fetchSemanticsNode().boundsInRoot.top,1f)
        ui.onNodeWithContentDescription("Close keyboard toolbar").performClick()
        ui.runOnIdle {assertTrue(closed)}
    }
    @Test fun fullScreenEditorDismissesFromSystemBackOrNavigationButton() {
        var dismissals=0
        var open by mutableStateOf(true)
        ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {
            if(open) SingleRowEditor({}, {dismissals++;open=false})
        }}
        ui.onNodeWithText("PREVIEW").performClick()
        ui.runOnIdle {assertEquals(0,dismissals)}
        androidx.test.espresso.Espresso.pressBack()
        ui.runOnIdle {assertEquals(1,dismissals);open=true}
        ui.onNodeWithContentDescription("Close keyboard toolbar").performClick()
        ui.runOnIdle {assertEquals(2,dismissals)}
    }
    private fun drag(source: String, target: String, hold: Boolean = true) {
        val from=ui.onNodeWithContentDescription(source).fetchSemanticsNode().boundsInRoot
        val to=ui.onNodeWithContentDescription(target).fetchSemanticsNode().boundsInRoot
        ui.onNodeWithContentDescription(source).performTouchInput {
            down(center)
            if (hold) advanceEventTime(700)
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
