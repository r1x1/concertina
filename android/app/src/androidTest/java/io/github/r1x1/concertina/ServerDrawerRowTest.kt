package io.github.r1x1.concertina

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ServerDrawerRowTest {
    @get:Rule val ui=createComposeRule()

    @Test fun rowsAndPencilsHaveSeparateTouchTargets() {
        val connected=ServerProfile.create("Shipyard","https://shipyard.example")
        val offline=ServerProfile.create("Build box","https://build.example")
        val calls=mutableListOf<String>()
        ui.setContent {
            ConcertinaTheme(false,ThemeCatalog.defaults[1]) {
                Column {
                    ServerDrawerRow(connected,ServerStatus("connected"),selected=true,unread=true,working=true,
                        onSelect={calls+="select Shipyard"},onEdit={calls+="edit Shipyard"})
                    ServerDrawerRow(offline,ServerStatus(),selected=false,unread=false,working=false,
                        onSelect={calls+="select Build box"},onEdit={calls+="edit Build box"})
                }
            }
        }
        ui.onNodeWithContentDescription("Server Shipyard").assertIsSelected().assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"Connected, Viewing, Working, Unread activity"),
        )
        ui.onNodeWithContentDescription("Edit server Shipyard").assertIsDisplayed()
        ui.onNodeWithContentDescription("Edit server Build box").assertIsDisplayed().performTouchInput {click()}
        ui.runOnIdle {assertEquals(listOf("edit Build box"),calls)}
        ui.onNodeWithContentDescription("Server Build box").assertIsNotSelected().performTouchInput {click()}
        ui.runOnIdle {assertEquals(listOf("edit Build box","select Build box"),calls)}
    }
}
