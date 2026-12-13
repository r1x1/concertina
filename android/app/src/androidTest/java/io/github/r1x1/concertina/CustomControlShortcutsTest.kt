package io.github.r1x1.concertina

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class CustomControlShortcutsTest {
    @get:Rule val ui=createComposeRule()
    @Test fun customSequenceSendsOnceAndChangingPanesClosesThePopup() {
        val target=mutableStateOf("pane-a");val sent=mutableListOf<String>()
        val items=ControlShortcutConfig.parse("Workspace = Space + L\nL")
        ui.setContent {MaterialTheme {Box(Modifier.size(340.dp,360.dp)) {
            ControlDockKey(true,false,true,Modifier.align(Alignment.BottomCenter).size(36.dp),{}, {sent+=ControlShortcutConfig.decode(it)},shortcuts=items,inputKey=target.value)
        }}}
        open();ui.onNodeWithContentDescription("Control shortcut Workspace").performClick()
        ui.runOnIdle {assertEquals(listOf("\u0000l"),sent)}
        open();ui.runOnIdle {target.value="pane-b"}
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        ui.runOnIdle {assertEquals(1,sent.size)}
    }
    @Test fun moreThanTwelveShortcutsHavePagesAndUseTheRightEntry() {
        val sent=mutableListOf<String>()
        val items=ControlShortcutConfig.parse((0..13).joinToString("\n") {"Key $it = ${('a'.code+it).toChar()}"})
        ui.setContent {MaterialTheme {Box(Modifier.size(340.dp,400.dp)) {
            ControlDockKey(true,false,true,Modifier.align(Alignment.BottomCenter).size(36.dp),{}, {sent+=it},shortcuts=items)
        }}}
        open()
        val firstRow = ui.onNodeWithContentDescription("Control shortcut Key 0").getUnclippedBoundsInRoot()
        val secondRow = ui.onNodeWithContentDescription("Control shortcut Key 3").getUnclippedBoundsInRoot()
        assertTrue(firstRow.top >= secondRow.bottom)
        ui.onNodeWithContentDescription("Next Ctrl shortcuts page").performClick()
        ui.onNodeWithText("2/2").assertIsDisplayed()
        assertEquals(firstRow.bottom, ui.onNodeWithContentDescription("Control shortcut Key 12").getUnclippedBoundsInRoot().bottom)
        ui.onNodeWithContentDescription("Control shortcut Key 13").performClick()
        ui.runOnIdle {assertEquals(listOf("n"),sent)}
    }
    @Test fun typingSlashRecordsAndSavesCtrlSlash() {
        var items by mutableStateOf(ControlShortcutConfig.parse("c"))
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[1]) {
            ControlShortcutsSheet(items, { text ->
                items = ControlShortcutConfig.parse(text)
                null
            }, {})
        } }
        ui.onNodeWithContentDescription("Add Ctrl shortcut").performClick()
        ui.onNodeWithText("Press keys").performTextInput("/")
        ui.onNodeWithText("Ctrl+/").assertExists()
        ui.onNodeWithText("Save").assertIsEnabled().performClick()
        ui.onNodeWithContentDescription("Edit Ctrl shortcut ^/").assertIsDisplayed()
        ui.runOnIdle { assertEquals("\u001f", ControlShortcutConfig.decode(items.last().keys)) }
    }
    @Test fun oneSaveKeepsTheRecordingAfterSystemBack() {
        var items by mutableStateOf(ControlShortcutConfig.defaults)
        var visible by mutableStateOf(true)
        var writes=0
        ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {
            if(visible) SettingsWindow {
                ControlShortcutsSheet(items,{text->
                    runCatching {items=ControlShortcutConfig.parse(text);writes++}.exceptionOrNull()?.message
                },{visible=false})
            }
        }}
        ui.onNodeWithContentDescription("Add Ctrl shortcut").performClick()
        ui.onNodeWithText("Space",substring=false).performScrollTo().performClick()
        ui.onNodeWithText("Press keys").performScrollTo().performTextInput("l")
        ui.onNodeWithText("Ctrl+Space").assertExists()
        val name=ui.onNodeWithText("Name")
        name.performScrollTo().performTextInput("^C")
        ui.onNodeWithText("Save").performClick()
        ui.onNodeWithText("Give each shortcut a different label.").assertExists()
        ui.runOnIdle {assertEquals(0,writes)}
        name.performTextReplacement("Workspace")
        ui.onNodeWithText("Save").performClick()
        ui.onNodeWithContentDescription("Edit Ctrl shortcut Workspace").assertIsDisplayed()
        ui.onNodeWithContentDescription("Save Ctrl shortcuts").assertDoesNotExist()
        androidx.test.espresso.Espresso.pressBack()
        ui.runOnIdle {
            assertFalse(visible)
            assertEquals(1,writes)
            assertEquals("\u0000l",ControlShortcutConfig.decode(items.last().keys))
            visible=true
        }
        ui.onNodeWithContentDescription("Ctrl shortcut list").performScrollToNode(hasContentDescription("Edit Ctrl shortcut Workspace"))
        ui.onNodeWithContentDescription("Edit Ctrl shortcut Workspace").assertIsDisplayed()
    }
    @Test fun recorderUndoClearCancelAndDragReorderKeepTheRightEntries() {
        val original=ControlShortcutConfig.parse("c\nd\nz")
        var items by mutableStateOf(original)
        ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {
            SettingsWindow {
                ControlShortcutsSheet(items,{text->runCatching {items=ControlShortcutConfig.parse(text)}.exceptionOrNull()?.message},{})
            }
        }}
        ui.onNodeWithContentDescription("Edit Ctrl shortcut ^C").performClick()
        ui.onNodeWithContentDescription("Clear recorded keys").performClick()
        ui.onNodeWithText("Press keys").performTextInput("ab")
        ui.onNodeWithText("Ctrl+A").assertExists();ui.onNodeWithText("B",substring=false).assertExists()
        ui.onNodeWithContentDescription("Undo last key").performScrollTo().performClick()
        ui.onNodeWithText("B",substring=false).assertDoesNotExist()
        ui.onNodeWithText("Press keys").performImeAction()
        ui.onAllNodesWithText("Enter",substring=false).assertCountEquals(2)
        ui.onNodeWithContentDescription("Cancel Ctrl shortcut recording").performClick()
        ui.runOnIdle {assertEquals(original,items)}
        val from=ui.onNodeWithContentDescription("Edit Ctrl shortcut ^C").fetchSemanticsNode().boundsInRoot
        val to=ui.onNodeWithContentDescription("Edit Ctrl shortcut ^Z").fetchSemanticsNode().boundsInRoot
        ui.onNodeWithContentDescription("Edit Ctrl shortcut ^C").performTouchInput {down(center);advanceEventTime(700);moveTo(to.center-from.topLeft,delayMillis=300);up()}
        ui.runOnIdle {assertEquals("d",items.first().keys)}
        ui.onNodeWithContentDescription("Remove Ctrl shortcut ^Z").performClick()
        ui.onNodeWithText("Cancel").performClick()
        ui.runOnIdle {assertTrue(items.any {it.keys=="z"})}
        ui.onNodeWithContentDescription("Remove Ctrl shortcut ^Z").performClick()
        ui.onNodeWithText("Remove").performClick()
        ui.runOnIdle {assertEquals(listOf("d","c"),items.map {it.keys})}
        ui.onNodeWithText("Reset defaults").performClick()
        ui.onNodeWithText("Cancel").performClick()
        ui.runOnIdle {assertEquals(listOf("d","c"),items.map {it.keys})}
        ui.onNodeWithText("Reset defaults").performClick()
        ui.onNodeWithText("Reset").performClick()
        ui.runOnIdle {assertEquals(ControlShortcutConfig.defaults,items)}
    }

    @Test fun shortcutGripDragsWithoutAHoldAndCancellationLeavesOrderIntact() {
        val original = ControlShortcutConfig.parse("c\nd\nz")
        var items by mutableStateOf(original)
        var writes = 0
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[1]) {
            ControlShortcutsSheet(items, { text ->
                items = ControlShortcutConfig.parse(text)
                writes++
                null
            }, {})
        } }
        val first = ui.onNodeWithTag("Reorder handle ^C", useUnmergedTree = true)
        val last = ui.onNodeWithTag("Reorder handle ^Z", useUnmergedTree = true)
        val distance = last.fetchSemanticsNode().boundsInRoot.center.y - first.fetchSemanticsNode().boundsInRoot.center.y

        first.performTouchInput { click() }
        ui.onNodeWithText("Edit Ctrl shortcut").assertDoesNotExist()
        first.performTouchInput {
            down(center)
            moveBy(Offset(0f, distance + 2f), delayMillis = 64)
            cancel()
        }
        ui.runOnIdle {
            assertEquals(original, items)
            assertEquals(0, writes)
        }
        first.performTouchInput {
            down(center)
            moveBy(Offset(0f, distance + 2f), delayMillis = 64)
            up()
        }
        ui.runOnIdle {
            assertEquals(listOf("d", "z", "c"), items.map { it.keys })
            assertEquals(1, writes)
        }
        ui.onNodeWithText("^C", useUnmergedTree = true).performTouchInput { click() }
        ui.onNodeWithText("Edit Ctrl shortcut").assertIsDisplayed()
    }

    @Test fun recorderGroupsSequenceControlsAndKeepsLargeTextKeyTargets() {
        var fontScale by mutableFloatStateOf(1f)
        ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {
            SettingsWindow {
                // Change the recorder's font scale without recreating the Android dialog.
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,fontScale)) {
                    ControlShortcutsSheet(ControlShortcutConfig.defaults,{null},{})
                }
            }
        }}
        ui.onNodeWithContentDescription("Add Ctrl shortcut").performClick()
        val undo = ui.onNodeWithContentDescription("Undo last key").assertIsNotEnabled().getUnclippedBoundsInRoot()
        val clear = ui.onNodeWithContentDescription("Clear recorded keys").assertIsNotEnabled().getUnclippedBoundsInRoot()
        val capture = ui.onNodeWithText("Press keys").getUnclippedBoundsInRoot()
        val save = ui.onNodeWithText("Save").assertIsNotEnabled().getUnclippedBoundsInRoot()
        assertEquals(undo.top,clear.top)
        assertTrue(undo.bottom<=capture.top)
        assertTrue(capture.bottom<save.top)

        ui.runOnIdle {fontScale=2f}
        ui.onNodeWithText("Add Ctrl shortcut").assertIsDisplayed()
        fun keyButton(key: String) = ui.onNode(hasText(key) and hasClickAction())
        assertTrue(keyButton("Enter").getUnclippedBoundsInRoot().top>=keyButton("Space").getUnclippedBoundsInRoot().bottom)
        for (key in listOf("Space","Tab","Esc","Enter","Up","Down","Left","Right","Backspace","Delete")) {
            val target = keyButton(key).performScrollTo().assertIsDisplayed()
            val bounds = target.getUnclippedBoundsInRoot()
            assertTrue("$key height",bounds.bottom-bounds.top>=48.dp)
            assertTrue("$key width",bounds.right-bounds.left>=48.dp)
        }
        keyButton("Space").performScrollTo().performClick()
        ui.onNodeWithText("Ctrl+Space").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Save").assertIsEnabled().assertIsDisplayed()
    }

    private fun open() {ui.onNodeWithContentDescription("Control").performSemanticsAction(SemanticsActions.OnLongClick) {it()}}
}
