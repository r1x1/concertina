package io.github.r1x1.concertina

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ActivityListDeviceTest {
    @get:Rule val ui = createComposeRule()

    @Test fun filtersReportsWithoutInferringApproval() {
        val server = ServerProfile("server","Lab","https://example.test")
        val record = ActivityRecord("s","Work","w","Checks","p","Terminal","child","Waiting for input",
            "Allow a change?",ActivityState.BLOCKED,"permission",null,"",ProgramIdentity.Terminal)
        val source = ActivitySource(server,true,false,"",true,listOf(record))
        var opened: ActivityRecord? = null
        ui.setContent {
            ConcertinaTheme(false,SystemTheme.Light) {
                Surface { Column(Modifier.fillMaxSize()) {
                    WorkspaceTabs(true,1) {}
                    ActivityList(listOf(source),"",{}) { selected,item ->
                        assertEquals(server,selected)
                        opened = item
                    }
                } }
            }
        }
        ui.onNodeWithText("Failed").performClick()
        ui.onNodeWithText("Waiting for input").assertDoesNotExist()
        ui.onNodeWithText("Unread").performClick()
        ui.onNodeWithText("Some tasks may be missing.").assertExists()
        ui.onNodeWithText("Allow").assertDoesNotExist()
        ui.onNodeWithText("Waiting for input").performClick()
        ui.runOnIdle { assertEquals(record,opened) }
    }
}
