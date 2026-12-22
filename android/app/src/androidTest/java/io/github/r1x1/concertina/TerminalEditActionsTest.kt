package io.github.r1x1.concertina

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TerminalEditActionsTest {
    @get:Rule val ui=createComposeRule()
    @Test fun rejectedRenameKeepsTheInputAndSupportsResetToAutomatic() {
        val target=TerminalRenameTarget("w","a",false,"My pane");var accept=false;var closed=0;var value=""
        ui.setContent {ConcertinaTheme(true,ThemeCatalog.defaults[0]) {
            TerminalRenameDialog(target,true,{value=it;accept}) {closed++}
        }}
        ui.onNodeWithText("Save").assertIsNotEnabled()
        ui.onNode(hasSetTextAction()).performTextReplacement("Codex")
        ui.onNodeWithText("Save").performClick()
        ui.onNode(hasSetTextAction()).assertTextContains("Codex")
        ui.runOnIdle {assertEquals(0,closed);accept=true}
        ui.onNode(hasSetTextAction()).performTextClearance()
        ui.onNodeWithText("Save").performClick()
        ui.runOnIdle {assertEquals("",value);assertEquals(1,closed)}
    }
}
