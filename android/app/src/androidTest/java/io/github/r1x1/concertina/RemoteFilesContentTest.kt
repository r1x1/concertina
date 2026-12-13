package io.github.r1x1.concertina

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class RemoteFilesContentTest {
    @get:Rule val ui = createComposeRule()
    private val pane = RemotePane(ServerProfile.Empty, "session", "pane", false)
    private val folder = RemoteItem("src", true)
    private val file = RemoteItem("README.md", false)

    @Test fun tapOpensAndLongPressOffersOneDownloadForTheSelection() {
        val browser = RemoteBrowser(pane, RemoteListing("/repo", listOf(folder, file)))
        val opened = mutableListOf<RemoteItem>()
        val downloads = mutableListOf<Set<RemoteItem>>()
        ui.setContent {
            MaterialTheme {
                Column {
                    RemoteFilesContent(browser, true, { opened.add(it) }, { downloads.add(it) })
                }
            }
        }
        ui.onNodeWithContentDescription("Download", substring = true).assertDoesNotExist()
        ui.onNodeWithText("Download").assertDoesNotExist()
        ui.onNodeWithText(file.name).performClick()
        ui.onNodeWithText(folder.name).performTouchInput { longClick() }
        ui.onNodeWithText(folder.name).assertIsOn()
        ui.onNodeWithText(file.name).assertIsOff().performClick()
        ui.onNodeWithText("2 selected").assertIsDisplayed()
        ui.onNodeWithText("Download").performClick()
        ui.onNodeWithContentDescription("Clear selection").performClick()
        ui.onNodeWithText("Download").assertDoesNotExist()
        ui.onNodeWithText(folder.name).performClick()
        ui.runOnIdle {
            assertEquals(listOf(file, folder), opened)
            assertEquals(listOf(setOf(folder, file)), downloads)
        }
    }
}
