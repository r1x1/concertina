package io.github.r1x1.concertina
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
@RunWith(AndroidJUnit4::class)
class TerminalControlButtonTest {
    @get:Rule val ui=createComposeRule()
    @Test fun ownershipRemainsAvailableAsAMenuAction() {
        ui.setContent {var controlled by remember {mutableStateOf(false)};MaterialTheme {WorkspaceActions("Shell","Server",true,controlled,true,null,
            onControl={controlled=!controlled},onPaste={false},onImage={},onFile={},onCopy={},onServers={},
            onPreferences={},onForwards={},onBrowser=null,onDismiss={},onClosePane=null,programResume=null)}}
        ui.onNodeWithText("Take control").performClick();ui.onNodeWithText("Release control").assertIsDisplayed().performClick()
        ui.onNodeWithText("Take control").assertIsDisplayed();ui.onNodeWithContentDescription("Take terminal control").assertDoesNotExist()
    }
}
